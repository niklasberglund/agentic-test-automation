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
`/api/elements/{id}`, `/api/elements/{id}/locators`, `/api/blobs/{hash}`,
`/api/plans`, `/api/plans/resolve`, `DELETE /api/plans/{id}`, `/api/execution-runs`,
`/api/device-sessions` (+ `/{id}` and `/{id}/capture`).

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

- **Naming runs only for a fingerprint that isn't already stored.** `ingestSnapshot`'s
  dedup branch never re-ingests elements, so naming a re-capture would buy names that
  are immediately discarded — and would fight the curation done on that view since.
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

`tokenUsage` is **null, not zero**, when no model was reached — a deduped re-capture, a
missing `ANTHROPIC_API_KEY`, or a namer that failed and fell back. That is what makes
"this capture was free" distinguishable from "this capture used no tokens", which is not
a thing, and it is why no toast appears on a re-capture. Pinned by
`SnapshotIngestorTest.token usage rides back on the capture that spent it, and only that
one`.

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
view fingerprints. Re-capturing an existing screen still dedups, and the dedup branch
never re-ingests elements — so **existing views keep their old element lists**. The
heuristic only benefits newly-created views; existing noise is curated with the UI.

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

Curation is durable: `ingestSnapshot`'s dedup branch only refreshes blobs, so ignoring
survives re-capture. `RepositoryServiceTest.archiving survives a re-capture of the same
view` pins that invariant — it is what the whole feature rests on.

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

The design decision: **a plan is generated once and then replayed verbatim.** There is no
runtime re-planning. If a plan is wrong, a human fixes the Markdown or the repository —
the planner never quietly rewrites its own mapping mid-test. Concretely:

- `resolve` has exactly three outcomes. Cache hit with dependencies intact → the stored
  plan, zero LLM. Cache miss → generate, validate, store, run (first generation is
  trusted). Cache hit with dependencies moved → **409** `plan_stale`, and the run stops.
- `DELETE /api/plans/{id}` is the only way a plan is ever replaced. It marks the plan
  `INVALIDATED`; the next `resolve` is a miss and generates afresh at `generation + 1`.
  Generation therefore counts *how many times a human accepted a re-plan*.
- A run is `PASSED` or `FAILED`. There is no third status.

### Cache key vs. dependency fingerprint

These are two different questions and used to be conflated, which is what made plans
nondeterministic in practice:

| | Question | Inputs |
| --- | --- | --- |
| `PlanCacheKey` | which test is this? | nlName + nlSteps, appVersionId, schema + prompt version, model |
| `PlanDependencies.fingerprint` | is the stored plan still valid? | the referenced elements' ref, description, kind |

`cacheKey` deliberately does **not** include `repoFingerprint`. It used to, and because
`FingerprintService` hashes every ACTIVE view/element/locator on the version, ignoring one
element on an unrelated screen changed the key for *every* test — so every plan missed the
cache, silently regenerated, and the mapping someone had accepted was thrown away.
`PlannerServiceTest.curating an element the plan does not reference leaves the plan
untouched` pins that.

`dependencyFingerprint` covers only what the plan actually names (`PlanDependencies.refs`
mirrors `resolveElements`, so `expectedViewAfter` pulls in the whole view as anchors). It
hashes each element's **meaning** — ref, description, kind — and deliberately **not its
locators**. A re-capture picking up a new xpath must not stale every plan on the screen;
that is `LocatorResolver`'s fallback list and locator health's job. A description or kind
change *is* stale-worthy: the element no longer means what it meant when the mapping was
made.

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
re-run, ungroundable step, stale plan) are in
**[samples/e2e-tests/README.md](samples/e2e-tests/README.md)**.

## Commit messages

Keep them to a single short subject line. No body/extended description, no
`Co-Authored-By` trailer, no generated-with footer.

## Tests

```bash
./gradlew test                      # all modules
./gradlew :backend:test             # backend only
```
