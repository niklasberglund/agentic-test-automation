# agentic-testing-framework

Kotlin/Gradle multi-module backend + a Vite/React web frontend. The backend keeps an
element repository of app screens ("views") captured from a device via Appium; the web
UI is where views and elements get named.

## Modules

| Module | What it is |
| --- | --- |
| `core-model` | Plan DSL, DTOs, enums shared by everything else |
| `backend` | Ktor HTTP API + SQLite (Exposed/Flyway) + Claude-backed planner |
| `crawler-core` | Appium page-source → element manifest + fingerprint |
| `crawler-cli` | `crawl` CLI that snapshots a running app into the backend |
| `test-library` | Runtime the sample e2e tests use |
| `samples/e2e-tests` | Sample suite exercising the test library |
| `web` | React 19 + Vite frontend (not part of the Gradle build) |

## Toolchain

- JDK: Gradle uses a **JVM 21 toolchain** (`build.gradle.kts`), resolved automatically —
  a newer local JDK (e.g. 25) is fine.
- Node 20+ / npm for `web/`.

## Build

```bash
./gradlew build            # all Kotlin modules (add -x test to skip tests)
cd web && npm install && npm run build
```

## Run (two processes)

```bash
# 1. Backend — http://localhost:8080
./gradlew :backend:run

# 2. Frontend — http://localhost:5173
cd web && npm run dev
```

Open **http://localhost:5173** — `/` redirects to `/views`.

Vite proxies `/api` → `http://localhost:8080` (override with `BACKEND_URL`), so the
frontend needs no base-URL config.

### Backend environment

- `PORT` — default `8080`
- `DATA_DIR` — default `data`, resolved against the process working directory; under
  `./gradlew :backend:run` that lands in `backend/data/` (`agentic.db` + `blobs/`)
- `ANTHROPIC_API_KEY` — required for the planner routes (`/api/plans/*`); the client is
  built from env at startup via `AnthropicOkHttpClient.fromEnv()`. Also enables element
  naming at capture (below) — without a key, captures still work and land unnamed.
- `ELEMENT_NAMING` — set to `false` to skip the naming pass with a key present

## API surface

`/api/apps`, `/api/apps/{id}/versions`, `/api/app-versions/{id}/views`,
`/api/app-versions/{id}/snapshots`, `/api/views/{id}`, `/api/views/{id}/elements`,
`/api/elements/{id}`, `/api/elements/{id}/locators`, `/api/blobs` (POST) + `/api/blobs/{hash}`,
`/api/plans`, `/api/plans/resolve`, `DELETE /api/plans/{id}`,
`/api/execution-runs` (+ `/{id}`), `/api/device-sessions` (+ `/{id}` and `/{id}/capture`),
`/api/app-versions/{id}/tools` (GET only — see "Custom domain tools").

There is no `/api/views` collection route — a 404 there is expected.

### Deleting a view

`DELETE /api/views/{id}` **archives** (soft), matching `DELETE /api/elements/{id}`.
`DELETE /api/views/{id}?purge=true` deletes for real — the view, its elements and their
locators — and returns 204.

The web UI's delete (✕ on a card in the grid, **delete view** on the detail page, both
behind a confirm) is always the purge. Archiving a view is not exposed in the UI,
because it doesn't do what someone deleting a bad capture wants: `ingestSnapshot` dedups
on (appVersion, fingerprint) **regardless of status**, so an archived view still absorbs
the next capture of that screen and the operator watches it vanish into a hidden row.
Deleting frees the fingerprint. `RepositoryServiceTest.deleting a view frees its
fingerprint for a fresh capture` pins both halves of that.

Blobs are deliberately left behind: `BlobStore` is content-addressed, so the same
screenshot bytes may back another view and deleting by hash could blank an unrelated
screen.

## Getting views into the repository

Apps and versions can be created from the web UI (**+ app** / **+ version** in the
rail) or via `POST /api/apps` and `POST /api/apps/{id}/versions`. App creation is
idempotent by name — posting an existing name returns that app instead of failing.

Views come from a device, two ways. Both land on the same `ingestSnapshot` path, so
they dedup against each other by fingerprint.

**This project targets real devices only — no emulators/simulators.** Prerequisites:

1. Developer options + USB debugging enabled on the phone, plugged in over USB.
2. `adb devices` lists it as `device`. `unauthorized` means the on-phone
   "Allow USB debugging?" prompt hasn't been accepted; empty means the cable/port
   isn't carrying data or the driver isn't up.
3. `appium` installed with the `uiautomator2` driver
   (`appium driver list --installed`). **You do not need to run it** — see below.

**Interactive (web UI).** Pick an app version, **Start session**, drive the app by
hand on the device, then name each screen and hit **Capture view**.

**Batch (CLI).**

```bash
./gradlew :crawler-cli:installDist
./crawler-cli/build/install/crawl/bin/crawl snapshot \
  --app MyApp --app-version 1.0 --view-name "login screen"
```

### Naming a capture (`SnapshotIngestor` + `ElementNamer`)

Both capture routes go through `SnapshotIngestor.ingest`, which names a screen with
Claude before handing it to `ingestSnapshot`. `AnthropicElementNamer` sends the
screenshot plus the element table and gets back, as structured output, a slug and
description per element and a description of the view.

The screenshot is the point. The hierarchy knows a node is a clickable `TextView` at
(48, 1290); only the picture knows it is the "forgot your password?" link under the
sign-in button.

Rules that hold the design together:

- **Naming runs only for the elements ingest is going to write** — the whole manifest for
  a new fingerprint, and on a re-capture only the elements the view has never seen (see
  [Additive ingest](#additive-ingest-a-re-capture-adds-what-it-revealed)). Anything else
  buys names that are discarded on arrival, because ingest leaves stored elements alone —
  and would fight the curation done on that view since.
- **It cannot move inside `ingestSnapshot`**, which runs in a SQLite transaction.
  Holding the write lock across a multi-second HTTP call would stall every other write.
- **A naming failure never fails a capture.** `ElementNamer`'s contract is total, and
  `SnapshotIngestor` catches anyway. A capture is the expensive half — the operator has
  the app on the right screen, in their hand — and unnamed elements are just a curation
  chore. Without `ANTHROPIC_API_KEY` the namer is `ElementNamer.NOOP`.
- **Proposed slugs are normalised and de-duplicated at ingest** (`uniqueSlug`), because
  a slug is half of the `view.element` ref a plan targets. A blank or missing proposal
  falls back to `element_N`, which is what every capture got before this existed.

`SnapshotIngestorTest` covers all of it with a fake namer — no API key in CI.

#### Reporting what a call cost

Anything that spends tokens says so where it was spent. `ElementNamer` returns a
`NamedManifest` (manifest + `TokenUsage`), `SnapshotIngestor` copies that onto the
`SnapshotResult`, and the capture response carries it to the caller: the web UI raises a
toast (`web/src/components/Toasts.tsx`, via `useTokenToast` in `useCaptureView`), the CLI
echoes a line.

`tokenUsage` is **null, not zero**, when no model was reached — a re-capture that revealed
nothing new, a missing `ANTHROPIC_API_KEY`, or a namer that failed and fell back. That is
what makes "this capture was free" distinguishable from "this capture used no tokens",
which is not a thing, and it is why no toast appears on a re-capture of an unchanged
screen. Pinned by `SnapshotIngestorTest.token usage rides back on the capture that spent
it, and only that one`.

`SnapshotResult.elementsAdded` rides along for the same reason: a re-capture that quietly
gained nine list rows would otherwise be indistinguishable from one that gained nothing.
The CLI echoes it; the web toast puts it in the message.

The toast is generic: `useToasts().push` takes any transient notice, and `useTokenToast`
is the wrapper that formats a `TokenUsage` and no-ops on null. Any future LLM-backed
action wired into the UI reports through the same pair. The planner routes
(`/api/plans/*`) are called by `test-library`, not the browser, so they have no toast to
raise — their spend surfaces in the run, not the UI.

### Ignored elements ("Ignored" in the UI = `ARCHIVED` in the API/DB)

Captured screens contain elements no test will ever target — most visibly the label
*inside* a button. Two mechanisms, deliberately both:

**1. Suppressed at extraction.** `ScreenCapture.isRedundantLabel()` drops a node that
is not itself actionable when a **clickable** ancestor already carries its own label.
It deliberately keeps: anything actionable at any depth; free-standing text with no
clickable ancestor (headings, errors, values — real assertion targets); and text under
an *unlabelled* clickable ancestor, where the child's text is the only identity that
container has. Note the ancestor test is `clickable` only — `scrollable` must never
qualify, or every row inside a `RecyclerView` would vanish.

*Scope limit:* `ViewFingerprint` hashes all parsed nodes, so this does **not** change
view fingerprints. Re-capturing an existing screen still dedups, and re-capture is
additive-only — it never *removes* an element — so **existing views keep the noise they
were captured with**. The heuristic only benefits newly-created views; existing noise is
curated with the UI.

**2. Ignored by hand.** The UI says "Ignored"; the API and DB say
`ElementStatus.ARCHIVED`. There is no `IGNORED` enum value — don't go looking for one.
Ignoring is `PATCH /api/elements/{id} {"status":"ARCHIVED"}`, restoring is the same
call with `"ACTIVE"` (`DELETE` also archives, but the UI uses PATCH both ways for
symmetry). Ignored elements drop out of `listElements` and `activeRepo` —
hence out of planner grounding — and change `repoFingerprint`, which busts the plan
cache. Restoring returns the fingerprint to its exact prior value.

On the canvas, an ignored element's box is drawn **only while its row is hovered**
(dashed, to read as excluded) — permanent boxes would undo the decluttering that
ignoring it was for, but no box at all leaves you unable to see where it sits.

Curation is durable: a re-capture matches an ignored element by identity key and leaves it
alone, so ignoring survives it. `RepositoryServiceTest.archiving survives a re-capture of
the same view` pins that invariant — it is what the whole feature rests on, and it is the
sharpest edge of additive ingest below. An ignored element must never be mistaken for a
missing one and added back as a fresh ACTIVE row; the operator would ignore it, capture
again, and watch it return.

### Additive ingest: a re-capture adds what it revealed

A single capture only ever sees one screenful. Anything below the fold of a scrollable
screen used to be unreachable: capturing again further down either deduped (same
fingerprint, elements discarded) or minted a second view of the same screen. So
`ingestSnapshot`'s dedup branch **reconciles** rather than only refreshing blobs — a view
is the union of every capture of it.

Reconciliation is by `elements.identity_key` (V4), which `ElementIdentity` in crawler-core
derives as **the element's best non-XPath locator plus an occurrence ordinal**. That
choice is the design:

- Two captures that synthesize the same primary locator would resolve to the same thing on
  the device, so identity and locatability are one concept rather than two that disagree.
- Preferring `resource-id`/`content-desc` over text is what stops **dynamic text** (a cart
  badge, a clock) minting a new identity — and a duplicate row — on every capture.
- The absolute XPath fallback is **excluded**, so an element with nothing else gets a blank
  key and is **skipped by a re-capture**. An XPath encodes a sibling index valid only at
  the scroll offset it was captured at; a `RecyclerView` recycles rows, so it would address
  a different row after a swipe. Refusing to add it is the conservative half of the trade —
  a missing element is a curation chore, a duplicated one silently splits the plan's
  grounding for that element.

The rules the branch holds to, each pinned by a test in `RepositoryServiceTest`:

- **Matched elements are never rewritten**, beyond refreshing bounds to stay in step with
  the screenshot blob the capture just replaced. Slug, description and status are curation.
- **Nothing is ever deleted.** An element absent from this capture is off-screen or
  conditionally rendered, not gone.
- **Added slugs are unique against what is stored**, not just against the manifest —
  `uniqueSlug`'s `taken` set is seeded from the DB on this path.
- **A view whose element rows all predate V4 is left on the old blobs-only path.** Their
  identity is null and unrecoverable, so every element would look new and the view would
  double in size. Delete and re-capture such a view to opt it in; the log says so.

*What this does not do:* it does not scroll. The operator (or the CLI) still has to put the
screen in the state worth capturing and capture it again — this is the half that makes
those repeated captures accumulate instead of collide. Automating the frame loop, deriving
the scroll offset from frame overlap and stitching a tall screenshot is a separate piece of
work; the occurrence ordinal in an identity key is the first thing that gets shaky under
it, since it is only stable while the set of duplicate rows on screen is.

### Page-source dialects

`UiHierarchyParser` must handle both hierarchy formats, and a test pins them as
equivalent (`ScreenCaptureTest`, fixtures `login-screen.xml` /
`login-screen-appium.xml`):

- `uiautomator dump` → `<node class="android.widget.Button" …>`
- Appium's uiautomator2 driver (what `getPageSource()` returns) → the element is
  **named after its widget class**, `<android.widget.Button class="…" …>`

Matching on a literal `node` tag drops the whole Appium hierarchy and yields zero
elements with `fingerprint = e3b0c442…` (SHA-256 of the empty string) — a capture
that reports success and contains nothing. That hash in a view row means the parser
matched no nodes.

### The Appium server is backend-managed

`AppiumServerManager` owns the server *process* the way `DeviceSessionService` owns
the sessions on it — starting a session lazily starts a server if none is up, via
`AppiumDriverLocalService`. Rules:

- A server already answering at the target URL is **used as-is**. Someone running
  their own `appium` with their own flags must not have it fought over or killed.
- Only **loopback** URLs are ever spawned; a remote Appium host has to be started
  there.
- What this process starts, this process stops (shutdown hook → `closeAllBlocking()`
  → `DeviceDriverFactory.shutdown()`). An external server is left running.
- `APPIUM_AUTOSTART=false` opts out and restores "start it yourself".

This is only coherent because the backend already has to run on the machine the
device is plugged into.

### Device sessions

`DeviceSessionService` (backend) holds live Appium drivers **in process memory**,
keyed by session id — a backend restart drops them, which is why the frontend treats
`GET /api/device-sessions` as the source of truth rather than local state. Notes:

- Sessions are Android/UiAutomator2 only, with `noReset` so attaching to a
  hand-navigated app is non-destructive. Omitting `appPackage` attaches to whatever
  is already on screen.
- `start` guarantees a live server before opening a driver (see above), so a driver
  failure is never "the server was down" — which is what makes Selenium's ambiguous
  "invalid address of the remote server or browser start-up failure" safe to
  reinterpret as a device/driver problem.
- A WebDriver is not thread-safe, so each session serialises driver calls behind a
  `Mutex`; blocking calls run on `Dispatchers.IO`.
- Idle sessions are reaped after 30 min, and a shutdown hook quits them all — a
  leaked driver holds the device hostage.
- Appium/device faults surface as **502** `device_session_error`; an unknown or
  already-closed session id is **404**.
- `DeviceDriver` is an interface so `DeviceSessionServiceTest` covers the lifecycle
  with a fake driver — no emulator needed in CI.

## Plans are deterministic

A **plan** is the bridge between the three layers: the Markdown says "tap the login
button" in English, the repository holds named elements with locators, and the plan is
Claude's mapping from one to the other — `s5 TAP login.login_button`. That mapping is a
guess, and `PlanValidator` can only check the ref *exists*, not that it is *right*.

The design decision: **a plan is generated once and replayed verbatim until the elements it
names actually change.** There is no re-planning *during* a run — a failing step fails the
test. Re-planning happens only at `resolve`, and only when the plan's own dependencies moved.
Concretely:

- `resolve` has exactly three outcomes. Cache hit with dependencies intact → the stored
  plan, zero LLM (the overwhelmingly common case). Cache miss → generate, validate, store,
  run. Cache hit with dependencies moved → supersede and re-plan at `generation + 1`, with
  the drift that caused it logged.
- **What does not re-plan**: curating a screen the plan never references, or a locator
  changing on an element it does. Only the referenced elements' ref/description/kind count.
- `DELETE /api/plans/{id}` marks a plan `INVALIDATED` and forces a fresh generation on the
  next resolve, without editing the Markdown or the repository.
- A run is `PASSED` or `FAILED`. There is no third status.

Plans are **not confirmed by a human** today: a re-plan activates immediately. The machinery
a confirmation flow would need is in place — plans are versioned by `generation`, superseded
rows are kept, and `PlanDependencies` already computes exactly what changed — so gating
activation behind review is an additive change, not a redesign.

### Cache key vs. dependency fingerprint

These are two different questions and used to be conflated, which is what made plans
nondeterministic in practice:

| | Question | Inputs |
| --- | --- | --- |
| `PlanCacheKey` | which test is this? | nlName + nlSteps, appVersionId, schema + prompt version, model |
| `PlanDependencies.fingerprint` | is the stored plan still valid? | the referenced elements' ref, description, kind; the called tools' ref, description, parameter names |

`cacheKey` deliberately does **not** include `repoFingerprint`. It used to, and because
`FingerprintService` hashes every ACTIVE view/element/locator on the version, ignoring one
element on an unrelated screen changed the key for *every* test — so every plan missed the
cache, silently regenerated, and the mapping someone had accepted was thrown away.
`PlannerServiceTest.curating an element the plan does not reference leaves the plan
untouched` pins that.

`dependencyFingerprint` covers only what the plan actually names (`PlanDependencies.refs`
mirrors `resolveElements`, so `expectedViewAfter` pulls in the whole view as anchors). It
hashes each element's **meaning** — ref, description, kind — and deliberately **not its
locators**. A re-capture picking up a new xpath must not re-plan every test on the screen;
that is `LocatorResolver`'s fallback list and locator health's job. A description or kind
change *does* trigger a re-plan: the element no longer means what it meant when the mapping
was made.

`repoFingerprint` is still stored on the plan row, as provenance only.

### Why there is no self-heal

There was one, and it is gone. `POST /api/plans/{id}/heal` re-planned with the failure
message appended and activated the result under the same cache key; the runner retried up
to `healAttempts` times and reported `HEALED`. It was removed because:

- It could only ever fix a *planner* mistake (a mis-grounded ref, a missing intermediate
  step). Stale locators, missing elements and real regressions all live outside the plan,
  so replanning could not touch them.
- Because a heal also did `resetApp()` and re-ran from step 1, it was a retry with an LLM
  call in the middle — any flake passed on the second attempt and got stamped `HEALED`,
  pointing the operator at drift that didn't exist.
- It re-planned from the *previous plan's* step descriptions rather than the Markdown, so
  repeated heals compounded away from what the test author wrote, while the Markdown
  still validated as the spec.

## Custom domain tools

Some things a test needs cannot be done through the app's UI: commanding the hardware the
app controls, seeding the backend it talks to, opening an incoming deep link. A **domain
tool** is a class in the test suite that does one of those, and that the planner can ground
plain English onto — `s4 CALL_TOOL mower.dock` next to `s2 TAP login.login_button`.

**A tool is a plan step, not an agent tool.** It is grounded once, at planning time, and
then replayed verbatim. Nothing calls a model during a run; that is the property everything
else here rests on, and an agentic tool call inside execution would end it.

### Writing one

Implement `AgenticTool` (`test-library`, package `com.agentictest.test.tools`) in your own
test source set and name it in
`src/test/resources/META-INF/services/com.agentictest.test.tools.AgenticTool`. That file is
the entire registration mechanism — `ToolRegistry.discover()` reads it with `ServiceLoader`
at suite startup. Deliberately not a scanned directory of scripts: a tool needs its domain's
SDK on the classpath, so registering one is already a build-file problem, and the service
route keeps compilation, types and dependency resolution for one line of config.

```kotlin
class DockMower : AgenticTool {
    override val ref = "mower.dock"                 // namespace.tool, like view.element
    override val description = "send the mower back to its charging station"
    override val parameters = listOf(ToolParam("timeout_s", "seconds to wait", required = false))
    override fun invoke(args: Map<String, String>): ToolResult {
        mowerApi.dock().awaitDocked()
        return ToolResult("mower docked")           // shown on the run's step frame
    }
}
```

`invoke` **throws to fail the step**. Tools reach real hardware, so they throw for real
reasons, and a swallowed exception would report a green step that never happened — the worst
case here, because a tool step has no screenshot anyone could check it against.

`samples/e2e-tests` has two working examples (`device.battery_level`, `device.deep_link`),
both non-destructive and both via `adb`.

### Tools run in the test process, never in the backend

The tool needs the domain's network and credentials; the machine running the tests has them.
So the manifest travels **on every `ResolveRequest`** rather than being configured
server-side — the process about to execute the plan is the only thing that can state its
tools without drifting from what will actually run. There is one manifest, and its producer
is its consumer.

`ToolCatalog` writes down what arrived, per app version, and `GET
/api/app-versions/{id}/tools` serves it to the web UI's **tools** section. That table is a
**mirror, not a registry**: nothing grounds against it, rows are never deleted, and there is
no write route. A tool deleted from the suite therefore stays listed with an old
`lastSeenAt` — plans that name it are still stored, and "this used to be a tool" is exactly
what someone reading a broken plan needs to see. The UI dims a row nobody has re-registered
in a fortnight.

### What is checked, and what is not

`PlanValidator` rejects a `CALL_TOOL` step whose tool is not in the manifest, that omits a
required argument, that passes an argument the tool never declared, or that also sets
`targetElementRef`. What it cannot check is whether calling `mower.dock` was the right
reading of "send it home" — same limit as element refs, same answer: the person who wrote
the Markdown owns that.

An invented argument is an error rather than something to ignore. A tool handed a parameter
it does not have was almost certainly mapped from an instruction it cannot carry out, and
dropping the argument would run a step that does less than the Markdown asked for.

### Determinism (the same split as elements and locators)

| | includes | rationale |
| --- | --- | --- |
| `PlanCacheKey` | **whether** tools exist (`promptVersion` `p1` vs `p1t`) | being told tools exist changes the plan the model would write |
| | **not** which tools exist | otherwise registering one tool misses the cache for every test — the `repoFingerprint` mistake again |
| `PlanDependencies.fingerprint` | ref + description + parameter **names** of the tools *this plan calls* | that is the mapping |
| | **not** the implementation, **not** parameter descriptions | rewriting how `mower.dock` reaches the mower is the locator case exactly; a parameter's prose only guides what a *future* plan would pass |

Consequences pinned by `ToolGroundingTest` and `ToolCatalogTest`:

- A suite with **no** tools gets a byte-identical prompt and a byte-identical dependency
  fingerprint to what it had before this feature existed. Nothing re-planned the day it
  shipped, and tool-free prompts still hit the prompt cache.
- Adding a tool no plan calls changes nothing for that plan.
- Rewording a tool a plan *does* call re-plans it: the tool no longer claims what it claimed
  when the mapping was made.
- Deleting a tool from the suite is drift, and the re-plan log names the missing ref.

A duplicate or malformed `ref` fails in `ToolRegistry`'s constructor, before any plan can be
grounded on it — two tools claiming one ref would make a plan's meaning depend on classpath
order, which is nondeterminism arriving through the back door.

### On the run storyboard

A `CALL_TOOL` frame has no screen to draw, so `StepFrame` fills the image slot with the ref
and arguments (equal-height frames; a short one mid-strip reads as a rendering bug) and shows
`toolOutput` underneath. That output is the whole record the step ran, which is why it is not
muted like the other metadata. A *failing* tool step still shows the device screenshot from
failure capture: "the mower didn't dock" and "the app never reflected that it docked" are
different bugs, and the screen is what separates them.

### Not yet: assertions on tool output

`ToolResult` carries only a `summary` today, and `ASSERT` cannot target a previous step's
tool output — "the mower reports it is docked" has to be checked through the UI or inside the
tool itself (throw). `ToolResult` is a data class precisely so it can gain a structured value
without breaking every implementation, but naming a prior step's output in the DSL is a
separate design question.

## Visualizing runs

`POST /api/execution-runs` is written by `test-library` after every run, pass or fail;
`GET /api/execution-runs` and `/{id}` read it back for `/runs` and `/runs/{id}` in the web
UI. Runs are **history** — once reported a run never changes, so the frontend hooks
(`web/src/api/runs.ts`) never invalidate or refetch, and there is no mutation path.

The read model joins three things the DB keeps apart: the run row, the stored `planJson`
(for each step's description, action and target), and `step_results` (for what happened).
Consequences worth knowing:

- **`steps` holds only the steps that were *attempted*.** Execution stops at the first
  failure, so a failed run has fewer steps than `stepCount` — which is the plan's full
  length. That difference is what `RunDetailPage` says as "5 of 7 steps attempted". Steps
  that never ran are absent rather than reported as skipped, because neither passed nor
  failed is the honest reading of a step nobody tried.
- **An `ASSERT` step's ref lives on `assertion.targetElementRef`, not `step.targetElementRef`.**
  `RunStepDto` falls back to it, mirroring `Executor.assertStep`. Without that, the
  storyboard resolves no view for assert frames and draws them blank — and the assert is
  usually the frame you most want to look at in a failed run.
  `ExecutionRunReadTest.an assert step exposes the ref from its assertion` pins it.
- **The storyboard resolves screenshots through the *current* repository**, by taking the
  view slug off each step's ref. Views can be deleted and a run outlives them, so
  `/runs/{id}?version=<appVersionId>` overrides which repository to draw against — that is
  what lets an old run be pointed at a fresh capture instead of showing empty frames.

`stepCount` and `failedStepId` are on the summary so the list page needs no step data:
three queries serve the whole list regardless of how many runs there are.

### Failure capture

A passing step's frame is drawn from the **repository** — the curated screenshot of the view,
with the target element boxed. Free, and correct: the step did what the plan said.

The failing step's frame is drawn from the **device**, captured at the moment it failed.
`AgenticTestRunner.withFailureCapture` takes a screenshot and the page source, `POST`s each to
`/api/blobs`, and hangs the returned hashes off that one step's `StepResultReport`
(`step_results.failure_screenshot_blob` / `failure_page_source_blob`, added by
`V3__failure_capture.sql`).

Why the swap matters: a step fails precisely when the app was **not** where the plan thought.
Drawing the repository's picture of the expected screen there is not merely unhelpful, it is
confidently wrong — it shows a screen that wasn't on the device. `StepFrame` therefore prefers
the captured image and drops the bounding box with it, since those coordinates describe the
expected screen. The page source is linked beside it, which is what distinguishes "the element
moved" from "the app was never on this screen".

Rules:

- **Only the failing step is captured.** Execution stops there, and shipping artifacts for
  every step would cost a round trip per step to re-photograph screens the repository already
  has.
- **Capture is best-effort, always.** `UiDriver.screenshot()`/`pageSource()` return null rather
  than throwing, and `PlanClient.uploadBlob` returns null on any upload failure. A device that
  just died is the *likeliest* moment for capture to fail, and losing the diagnostic must never
  replace the real failure with a capture failure. Both null → hashes stay null, one warning
  logged, the run reports exactly as before. `AgenticTestRunnerTest` pins all three paths.
- **It is captured in the runner, not the executor**, because that is the last moment the app is
  still on the failing screen — `resetApp` before the next test wipes it.
- Blobs are content-addressed, so two runs failing on the identical screen share one file.

## Running the sample test suite

`samples/e2e-tests` is the M1 proof: `login.test.md` planned by Claude against the
repository and executed through Appium. It needs a device, the backend, an
`ANTHROPIC_API_KEY` and My Demo App installed, so it is **excluded from
`./gradlew build`** and run explicitly:

```bash
./gradlew :samples:e2e-tests:e2eTest
./gradlew :samples:e2e-tests:e2eTest -Dagentic.tags=smoke   # tag selection
```

Run config lives in `samples/e2e-tests/src/test/resources/agentic-test.properties`
(`appName`, `appVersion`, `cap.*`), every key overridable by env var in UPPER_SNAKE —
`APP_VERSION` is how CI names the build actually on the device. The Markdown never names
an app or version; that is what keeps a test version-agnostic.

Tests are JUnit + Appium on this machine. The backend's only run-time role is serving the
plan; the web UI has none at all.

Full setup, curation notes and the "what a correct M1 looks like" checklist (cache hit on
re-run, ungroundable step, targeted re-plan) are in
**[samples/e2e-tests/README.md](samples/e2e-tests/README.md)**.

## Commit messages

Keep them to a single short subject line. No body/extended description, no
`Co-Authored-By` trailer, no generated-with footer.

## Tests

```bash
./gradlew test                      # all modules
./gradlew :backend:test             # backend only
```
