# agentic-testing-framework

Kotlin/Gradle multi-module backend + a Vite/React web frontend. The backend keeps an
element repository of app screens ("views") captured from a device via Appium and a
history of the runs planned against it; the web UI is a **test report** over that
history, with the repository — where views and elements get named — as one of its
sections.

## Modules

| Module | What it is |
| --- | --- |
| `core-model` | Plan DSL, DTOs, enums shared by everything else |
| `backend` | Ktor HTTP API + SQLite (Exposed/Flyway) + LLM-backed planner (OpenRouter) |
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

`./run.sh` does both in one terminal (`--build` builds first, `--build-only` just
builds). The ports are fixed rather than negotiated — the Vite proxy targets :8080 and
everything here says to open :5173 — so it **kills whatever is already listening** on
either port and starts fresh, waits for the API to answer before starting Vite, and
passes `--strictPort` so Vite cannot hop to :5174 where nobody is looking. Ctrl-C stops
both. `PORT` and `WEB_PORT` override.

It also pins `DATA_DIR` to **the main checkout's** `backend/data`, found via `git rev-parse
--git-common-dir`, and prints the path it settled on. `DATA_DIR` is resolved against the
backend's working directory, so a git worktree otherwise gets its own empty `agentic.db` —
and an operator who opens the UI to find their apps, views and runs missing has no way to
tell that from a wipe. One repository, one dataset. An explicit `DATA_DIR` still wins.

Open **http://localhost:5173** — `/` redirects to `/dashboard`. See
[The web UI is a test report](#the-web-ui-is-a-test-report) for the five sections and
what each of them can and cannot answer today.

Vite proxies `/api` → `http://localhost:8080` (override with `BACKEND_URL`), so the
frontend needs no base-URL config.

### Backend environment

- `PORT` — default `8080`
- `DATA_DIR` — default `data`, resolved against the process working directory; under
  `./gradlew :backend:run` that lands in `backend/data/` (`agentic.db` + `blobs/`)
- `OPENROUTER_API_KEY` — required for the planner routes (`/api/plans/*`); one
  `OpenAIOkHttpClient` pointed at OpenRouter is built at startup and shared. Also enables
  element naming at capture (below) — without a key, captures still work and land unnamed.
- `ELEMENT_NAMING` — set to `false` to skip the naming pass with a key present
- `OPENROUTER_PLANNER_MODEL` / `OPENROUTER_NAMING_MODEL` — the **initial** model for each,
  used only while the `settings` table has no row for it. Once anyone saves in the UI, the
  stored value wins and these are ignored. See [Which model runs](#which-model-runs).
- `SUITE_PROJECT_DIR` / `SUITE_GRADLE_TASK` — where and what **Run tests** spawns. See
  [Running the suite from the UI](#running-the-suite-from-the-ui).

## API surface

`/api/apps`, `/api/apps/{id}/versions`, `/api/app-versions/{id}/views`,
`/api/app-versions/{id}/snapshots`, `/api/views/{id}`, `/api/views/{id}/elements`,
`/api/elements/{id}`, `/api/elements/{id}/locators`, `/api/blobs` (POST) + `/api/blobs/{hash}`,
`/api/plans` (`?testKey=`, `?status=` — `FAILED` is how the report reads planning failures),
`/api/plans/resolve`, `DELETE /api/plans/{id}`,
`/api/execution-runs` (+ `/{id}`), `/api/device-sessions`
(+ `/{id}`, `/{id}/capture` and `/{id}/capture-scrolling`),
`/api/app-versions/{id}/tools` (GET only — see "Custom domain tools"),
`/api/launches` (POST starts the suite, GET lists) + `/{id}` and `/{id}/stop`,
`/api/models` (GET, the curated model list) and `/api/settings/models` (GET + PUT).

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
hand on the device, then name each screen and hit **Capture view**. For a screen taller
than the screen, **Capture scrollable view** instead — it scrolls the device itself and
unions the frames into one view (see [Scrolling
capture](#capturing-a-screen-that-does-not-fit-capture-scrollable-view)).

**Batch (CLI).**

```bash
./gradlew :crawler-cli:installDist
./crawler-cli/build/install/crawl/bin/crawl snapshot \
  --app MyApp --app-version 1.0 --view-name "login screen"
```

### Naming a capture (`SnapshotIngestor` + `ElementNamer`)

Both capture routes go through `SnapshotIngestor.ingest`, which names a screen with a
vision model before handing it to `ingestSnapshot`. `OpenRouterElementNamer` sends the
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
  chore. Without `OPENROUTER_API_KEY` the namer is `ElementNamer.NOOP`.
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
nothing new, a missing `OPENROUTER_API_KEY`, or a namer that failed and fell back. That is
what makes "this capture was free" distinguishable from "this capture used no tokens",
which is not a thing, and it is why no toast appears on a re-capture of an unchanged
screen. Pinned by `SnapshotIngestorTest.token usage rides back on the capture that spent
it, and only that one`.

`SnapshotResult.elementsAdded` rides along for the same reason: a re-capture that quietly
gained nine list rows would otherwise be indistinguishable from one that gained nothing.
The CLI echoes it; the web toast puts it in the message.

`TokenUsage.model` names what spent them, and the toast's detail line ends with it. A
token count means something different on each model, and the model is now a setting
someone may have changed this morning. Summing two usages from *different* models drops
the name rather than picking one — in practice they always agree, since one operator
action reads the setting once.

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
derives as **the most distinguishing evidence available, preferring what is stable**:

1. a `content-desc` unique on the screen;
2. else a `resource-id` unique on the screen;
3. else the composite of class + id + description + **text**, when that is unique;
4. else **the row the element sits in**, plus its role within that row;
5. else occurrence order.

Steps 3 and 4 are the ones that matter, and they are why this is *not* "the element's best
locator" — which is what it was first built as, and what a real device disproved twice.

**Step 3.** Android list adapters give every row the same `content-desc` and vary only the
text: on a real catalog every product title is `content-desc="Product Title"`. Keying on the
best locator made row N of every frame collide with row N of the first, so a scrolling
capture reported itself exhausted after one screenful. A repeated `content-desc` is a
**class label, not an identity**; once it repeats, the text says which row this is.

**Step 4** (`rowScopedKey`). Step 3 fixes the titles and leaves the rest: a price of
`$ 15.99` that a dozen products share, and a product image with a generic description and no
text at all, are identical in every attribute. Because the occurrence ordinal counts *within
a frame* and restarts each frame, the second frame's `$ 15.99` cells mint the keys the first
frame already stored and are discarded as already-seen — distinct elements **collapse** onto
one row. Measured before step 4 existed: 24 product titles captured, but only 14 of the
prices and 6 of the 24 images.

The distinguishing information is one sibling away — the cell has no unique value, but its
*row* does. So the walk goes up from the element and takes the first ancestor that both
**contains exactly one element in this element's role** (class + id + description) and
**has a signature unique on the screen** (the text of everything under it). The role test is
what makes the chosen ancestor *the row*: without it the walk climbs straight past to the
`RecyclerView`, whose subtree holds two dozen price cells, for which "the price cell" means
nothing. The result is "the image of the row that says *Sauce Labs Onesie, $ 7.99*" rather
than "the fifth thing called Product Image".

The cost of reaching for text at all is that a relabelled element reads as a new one.
Confining steps 3 and 4 to values that are *not* unique on the screen keeps that narrow — a
stable one-off element (a cart badge, a clock) never gets past step 1 or 2.

**Changing any of this breaks stored views.** A key is compared against what the next
capture derives, so a view captured under one derivation cannot be reconciled against
another: every element would look new and the view would double. `ElementIdentity.FORMAT` is
stamped on every key, and `storedIdentity` treats a view whose keys all carry an older
format exactly as it treats one captured before keys existed — blobs-only, delete and
re-capture to opt in. **Bump `FORMAT` whenever the derivation changes.**

An element with no id, description or text gets a **blank key** and is **skipped by a
re-capture**: all that is left is an absolute XPath, which encodes a sibling index valid
only at the scroll offset it was captured at, and a `RecyclerView` recycles rows. Refusing
is the conservative half of the trade — a missing element is a curation chore, a duplicated
one silently splits the plan's grounding for that element.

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

This is the mechanism; **Capture scrollable view** below is what drives it. Capturing the
same screen twice by hand — with a scroll in between, from the UI or the CLI — accumulates
in exactly the same way.

### Capturing a screen that does not fit: "Capture scrollable view"

`POST /api/device-sessions/{id}/capture-scrolling` reads the screen, scrolls it, and reads
again until it stops yielding elements it has not already given up. Every frame lands in
the view the **first** one created, so the result is one view holding the union of the
whole screen. `DeviceSessionService.captureScrolling` owns the loop and holds the session's
lock for its whole duration — a plain capture interleaved with these swipes would read a
hierarchy from an offset nobody asked for.

Routing is the crux, and it is deliberately split:

- **The first frame routes by fingerprint**, like any capture. Pressing the button on a
  screen already in the repository extends that view instead of forking it.
- **Later frames route by view id** (`RepositoryService.mergeIntoView`), because scrolling
  changes the fingerprint the moment the hierarchy's *shape* changes — a `RecyclerView`
  recycling rows, a section header coming into range. Routing them by fingerprint would
  scatter one screen across several views, which is the problem this exists to solve. The
  operator pressing the button is the assertion that these frames are one screen.

That assertion needs a guard, and the guard is **overlap**: a frame sharing no identity key
with what is stored is not this screen scrolled, it is somewhere else — the swipe navigated.
`mergeIntoView` returns null, the loop stops, and the offending frame is discarded whole
(not ingested as its own view: the operator asked for one screen, and a half-captured second
one is not something they can act on). One element in common is enough; requiring several
would throw away the legitimate case of a list whose rows are nearly all replaced by one
scroll.

*How strong that guard actually is:* weaker than it sounds. A persistent app bar or the
list container itself appears in every frame of the same activity, so the intersection is
rarely empty and the guard mostly catches a jump to a genuinely different screen. It is a
backstop against the worst outcome, not a proof that two frames are the same screen.

**The gesture is `mobile: scrollGesture`, never `swipeGesture`.** Both move the list; a
swipe is a *flick*, which hands the content to the fling physics and lets it coast. Measured
against a real catalog, a 0.6 swipe travelled well over a screen: consecutive frames had no
content in common, a whole product fell between them and was never captured, and the overlap
guard could not see the gap because the app bar and the list container were in both frames
regardless. A scroll moves by the fraction it is asked for and stops. `SCROLL_PERCENT` is
0.6 rather than 1.0 for the same reason — consecutive frames *must* overlap.

Three endings, all reported as `ScrollCaptureStop` and all shown in the panel, because two
of them mean the view is a **prefix** of the screen:

| | means |
| --- | --- |
| `EXHAUSTED` | a frame added nothing — the bottom, or a swipe that moved nothing |
| `FRAME_LIMIT` | `maxFrames` hit; there is probably more below |
| `LEFT_THE_SCREEN` | the overlap guard tripped; frames before it are kept |

**It does not refresh bounds on matched elements** (`reconcileElements(refreshBounds = false)`).
An element's box is written once, by the frame that first saw it, in canvas coordinates —
see below. Rewriting it from a later frame would move it to where it happened to sit at a
different scroll offset.

### The stitched screenshot (`ScrollStitcher`)

The view's picture is every frame joined into one tall image, and element bounds are stored
in that same space, so a box drawn on it lands where the element actually is. Measured on My
Demo App's catalog: 11 frames become one 960×9779 screenshot, boxes spanning y=176 to 9621.

**The offset is measured, not asked for.** Not from the device (UiAutomator2 has no reliable
scroll-position API) and not from what the gesture requested (what actually moves depends on
fling, over-scroll and how much content is left). It is measured twice over, and which one
leads matters:

- **The pixels lead.** Every plausible shift is scored by how well it lines the two
  screenshots up — coarse stride then fine — and the winner is taken if it is decisively
  better than a typical candidate.
- **The hierarchy is the fallback.** Elements present in both frames each give one Δy, and
  the largest cluster of agreeing Δy is the scroll. It costs nothing and it answers when the
  pixels cannot: a blank or repetitive region where no shift fits better than another.

It was the other way round, and that cost a row of the catalog. The hierarchy's answer is
only as good as the number of elements two frames share, and a scroll of nearly a screenful
shares very few — one frame matched 10 elements where its neighbours matched 25, its cluster
landed one product row out, and 832px of screen was never recorded. The canvas came out a
row short and a row of shirts was simply absent from it. Pixels are dense where the
hierarchy is sparse, and two rows of different products disagree even when their layout is
identical.

Two rules keep the pixel search honest, both learned the hard way:

- **It must be able to reach the hierarchy's answer.** Otherwise the two are not being
  compared, and whatever a truncated search turns up wins by default. The first pair has no
  known container yet, so its region was the matched elements alone, the range stopped at
  688px, and a 958px scroll was answered with 126.
- **It never runs when the hierarchy says nothing moved.** Every matched element agreeing at
  zero is far better evidence than pixels, which will always find a few pixels of "scroll" in
  the noise — and a frame recorded as having scrolled is a frame whose stationary elements
  get counted as chrome.

Matching across frames only works because an identity key survives scrolling; the stitcher
could not have been built before row scoping.

**The content band is the scroll container's own bounds**, found as the smallest element that
never moved and vertically contains everything that did. Frames contribute only that band;
the header comes from the first frame and the footer from the last, so pinned chrome is drawn
once instead of repeating down the image.

Taking the band from "the lowest pinned element near the top" instead put its edge at the
bottom of the *heading* (y=398) when the list actually starts at the container (y=477). Those
79px are pinned blank space, unrelated to the scroll, so pasting a later frame's copy of them
at that frame's offset painted blank over real content and tore a gap through every seam —
the product images came out sliced in half. The rule underneath: a row of pixels may be
copied from frame *i* only if it is related to frame *i−1* by the measured scroll. Inside the
container that holds; one pixel outside it does not.

Three more rules, each one paid for by a broken capture:

- **A pair of frames that did not scroll teaches nothing about what is pinned.** Everything
  is stationary in it, so every product row halfway down the screen reads as chrome. The
  loop's *last* pair is normally exactly that — a frame revealing nothing is how it learns it
  has hit the bottom — and letting it vote pulled the footer into the middle of the list.
- **Chrome is what never moved, not what once didn't.** An earlier version accumulated the
  highest header and lowest footer across all frames, so one element sitting still for one
  pair permanently collapsed the band. On the real catalog the content strip shrank to 45px
  and the stitched image came out 95% black.
- **An implausibly thin band is abandoned rather than obeyed** (`MIN_CONTENT_FRACTION`).
  However the band is measured, a tiny one means the measurement is wrong. Repeating a
  toolbar down the image is cosmetic; losing the image is not, and those two failures should
  not be one decision away.

Stitching is the **last** thing the loop does and is never fatal: if it cannot be trusted,
`render()` returns null, the view keeps the first frame's screenshot, and the capture is
exactly what it was before stitching existed. The elements are the capture; the picture is
how it gets read.

`CatalogScrollStitchTest` runs against two real consecutive frames of the catalog, dumped
off a Pixel — every stitching bug above was found on real frames and none of them on
synthetic ones, which had the shape the code expected rather than the shape an Android
screen has. Overlapping bands are overwritten rather than clipped to the newly-revealed
strip, so a seam is invisible when the offset is exact.

`ScrollStitcher` logs `frame N: matched=… hierarchy=…px pixels=…px` per frame and the band
it settled on. That line is how the row-loss bug was found — the frames all read ~958px and
one read 126px — and a stitched capture that comes out wrong is close to undiagnosable
without it.

**Verifying a stitch:** capture, then take a live `adb exec-out screencap` at a known scroll
depth and correlate it against the stored image. A correct stitch matches the device with a
residual of **zero** over a full screen; the failures above all showed up as either a large
residual or content that could not be found in the canvas at any offset.

On the web side a stitched screenshot is many screens tall, so the canvas scrolls inside its
own frame (`.canvas--tall`, past 3:1) and **reveal works both ways**: clicking a box scrolls
the element list to its row, and clicking a row scrolls the canvas to its box. Without the
second half, hovering a row for an element eight screens down lights up a box nobody can see.

The boxes hang off `.canvas__stage`, not `.canvas`, and that is load-bearing: a percentage
`top` resolves against the containing block's height, so the moment `.canvas` gained a
`max-height` to scroll a tall capture, every box was laid out against the visible window
instead of the picture and collapsed into the top of the frame. The stage is always the
image's full height.

Nothing records that a view scrolls — the tall screenshot *is* the record — so both places
that care read it off the loaded image's natural size, past the same 3:1 (`isTallCapture`,
`web/src/components/tallCapture.ts`). On the **views listing** a card is always one phone
screen tall: a stitched capture is cropped to its top screenful (`object-fit: cover`) and
carries a `scrollable` badge. Contained into a 9:16 frame it would be an unreadable
hairline, and left to lay itself out it grew the card fifteen times its neighbours — an
in-flow `height: 100%` resolves against an indefinite height, so the listing image is
absolutely positioned and contributes nothing to the frame's size.

**The known limit — rows that are identical to each other.** Identity still bottoms out at
occurrence order, and the ordinal is only stable while the set of duplicates on screen is.
Row scoping (step 4 above) moved that boundary a long way out: it now takes two rows alike
in *every* text they contain before anything is indistinguishable. A list of genuinely
identical rows — same label, same value, no ids — will still mis-match across frames.

`DeviceSessionServiceTest` covers the loop against a fake driver with a scripted frame
sequence: the union, the frame limit, the overlap guard, and pressing it on a screen that
already has a view. No device in CI.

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
the model's mapping from one to the other — `s5 TAP login.login_button`. That mapping is a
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

### A plan that could not be made is an outcome, and it is reported

**An empty plan is rejected.** `PlanValidator` used only to check the steps it was given, so a
step list of length zero validated perfectly — there was nothing to find fault with. That is
not a hypothetical: asked to plan "user can log in with valid credentials" against an app
version whose repository holds no login screen, the model has nothing to map onto and returns
no steps. The result was stored `ACTIVE`, hit the cache forever after, executed in zero time
and reported **`PASSED`** — a test that could not be planned was indistinguishable from one
that worked, which is the single worst outcome this design can produce. An empty step list is
never a correct reading of a test.

**A grounding failure is stored, because otherwise nothing in the report can see it.** Every
panel of the web UI is derived from execution runs, and this is the one bad outcome that
produces none: `resolve` throws, the suite errors, and no run is ever reported. The test simply
stops appearing, which reads like nobody ran it.

So `resolve` records the attempt as a plans row with `status = FAILED` — the value `PlanStatus`
has always carried and nothing ever wrote — with `error` holding the validator's problems
(`V8__plan_failures.sql`) and `plan_json` holding whatever steps the model did produce, so what
it reached for is visible beside what was wrong with it. Rules:

- **It is never readable as a plan.** `findActivePlan` filters on `ACTIVE`, so a failure can
  never be executed or hit the cache; the next resolve plans from scratch exactly as before.
- **A failed attempt consumes a generation number.** It was that generation's try.
- **Recording it must never displace the failure.** The write is wrapped and swallowed on error
  — the caller is mid-throw with the real diagnosis.
- `GET /api/plans?status=FAILED` serves them. The web UI shows a table on `/analytics` and a
  banner on `/dashboard`, deliberately *above* the verdict and *inside* the no-runs empty state:
  a test that could not be planned is neither passed nor failed and appears in none of the
  counts, and a suite whose every test failed to plan looks exactly like a suite nobody ran.

This is not a `<Pending>` panel — the data is real, and it is styled as the failure it is.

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

### Which model runs

Two models, chosen independently, both OpenRouter slugs, both global to the backend rather
than per app version — which model reaches which provider is a fact about this deployment,
not about an app. `ModelSettingsService` owns them, `GET /api/models` serves the curated
shortlist (`ModelCatalog`) the UI's dropdowns are drawn from, and `PUT /api/settings/models`
writes the choice to the `settings` table.

- **The model is read per call, never captured at construction.** Both clients are built
  once at startup, so `PlannerModelClient.model` and the namer's read are properties that
  hit the service. Otherwise every change would need a restart, and being able to switch the
  naming model and re-capture in ten seconds is the whole feature.
  `ModelSettingsTest.an update is visible to the next read without rebuilding anything` pins it.
- **Changing the planner model re-plans everything, by design.** `model` is in `PlanCacheKey`,
  so a different model is a different key. Note the shape of that: a new key is a cache
  **miss**, not a superseded plan — no drift log, and `generation` restarts at 1, unlike the
  dependency drift in the table above. That is the honest reading, since nothing links the
  old mapping to the new key. Migrating to OpenRouter did this once on its own, because
  `claude-opus-5` became `anthropic/claude-opus-5`; `V6__model_settings.sql` says so.
- **Changing the naming model changes nothing that is stored.** Names are written once at
  capture and curated by hand from then on; a re-capture never rewrites an existing element.
- **The curated list is a shortlist, not a whitelist.** Any slug is accepted — OpenRouter is
  the authority on what exists, and a list that cannot be escaped goes stale the week a model
  ships. Every listed model was checked for structured-output support, which is not optional:
  both calls read the response back as a typed POJO and have no prose fallback. Sending
  `provider: { require_parameters: true }` keeps OpenRouter from routing to an endpoint of the
  right model that would ignore `response_format`.
- **The one refusal: a model that cannot see, for naming.** `ModelCatalog.isKnownTextOnly`
  gates it and the route 400s. It would not error at runtime — it would name elements from the
  mechanical description alone and the capture would land looking fine, which is the exact
  outcome the screenshot is there to prevent. An *unknown* slug is not checked: the same
  incompleteness that makes the catalog non-exhaustive makes it unable to rule on what is
  outside it.

`PlanPojoSchemaTest` is what proves the structured-output schemas still derive and validate —
no API key needed, since `responseFormat(Class)` validates while the params are built. Without
it the failure surfaces as a 500 on a live resolve, because every unit test fakes the client.

#### Blank is absent (`toPlanStep`)

Strict JSON-schema mode makes **every** property required — that is the price of getting a typed
object back instead of prose — so a model with nothing to say for an optional field sends `""`
rather than omitting it. Anthropic's structured output omitted them. The plan DSL's contract is
null-means-absent, and `toPlanStep` in `OpenRouterPlannerClient.kt` is where the one becomes the
other; `PlanStepMappingTest` pins it.

This is not tidying. `PlanValidator` rejects a non-`CALL_TOOL` step whose `toolRef` is non-null —
correctly, since a TAP that names a tool is a mis-mapping — so a `toolRef` of `""` fails **every**
plan, burns the single allowed retry, and reports `UngroundableStepException` on a plan whose refs
are all correct. The nested `assertion` gets the same treatment for a quieter reason: strict mode
fills it in on every step, and `PlanDependencies` reads assertion refs, so a stray one on a TAP
would enlarge the plan's dependency set and re-plan it for a change to an element it never touches.
Normalise at the boundary; the validator's rule is right.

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

This holds even though the backend can now *start* the suite (see [Running the suite from the
UI](#running-the-suite-from-the-ui)) — it spawns a process, it does not execute a plan, and no
tool is ever loaded into it.

The tool needs the domain's network and credentials; the machine running the tests has them.
So the manifest travels **on every `ResolveRequest`** rather than being configured
server-side — the process about to execute the plan is the only thing that can state its
tools without drifting from what will actually run. There is one manifest, and its producer
is its consumer.

`ToolCatalog` writes down what arrived, per app version, and `GET
/api/app-versions/{id}/tools` serves it to the web UI's **Repository → tools** section
(`/repository/tools`). That table is a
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

## The web UI is a test report

The frontend implements **B2 — Dashboard**, chosen from the mockups in `design-proposals/`.
The organising unit is a *launch* (one invocation of the suite) and the five sections are:

| Route | Answers |
| --- | --- |
| `/dashboard` | is it OK right now, and where do I look — summary and routing only, no filters |
| `/launches` | each execution, expandable to its runs, and where a run is **started**; `/runs/{id}` is the storyboard |
| `/tests` | each test case over time — pass rate, trend, streak; `/tests/{testKey}` is one test |
| `/analytics` | trends and why — results over time, worst tests, token spend, the re-plan log |
| `/repository` | the ground truth: views, elements, captures, and `/repository/tools` |

**`/launches` is labelled "Test runs" in the UI** — in the nav, its heading, the crumbs that
lead back to it, and the 409s about the device. The entity, the table, the routes and every
identifier are still `launch`: "launch" is what a suite invocation *is* to the backend, and
"test runs" is what the person reading the report came to see. Renaming the route would break
links people have pasted, which is the same reason the pre-B2 URLs still redirect.

The repository lives *inside* the report rather than beside it, because a failing test and
the screen it failed on are one investigation — the storyboard links into it and analytics
sends you there when an element's locators decay. Its sub-pages are a `.subnav`, not top-level
entries: the top nav is five and stays five, or it stops being an architecture and becomes a
list of features.

**Pre-B2 URLs redirect** (`/views`, `/views/:id`, `/tools`, `/runs`) — a view detail page is
the sort of link people paste to each other.

`/settings` is **not a sixth section**, and is reached by a gear at the right end of the top
bar rather than from the nav. It changes what the backend will *configure* itself to do, which
is a standing choice rather than an act; and it is not a repository sub-page either — the
subnav's stated meaning is "what a plan can be grounded onto", and a model choice is not that.
It holds the two model dropdowns and nothing else.

The five sections are otherwise a report, with one deliberate exception: **Run tests** on
`/launches`. Starting a run is not configuration and not a repository edit — it is the act the
whole report is about, and it belongs on the page that shows the result rather than behind a
gear.

### The design it replaced is preserved, not deleted

`design-proposals/proposal-i-inspector/` holds the previous UI — dark, hairline, one signal
colour meaning "this is the element you are looking at" — as a runnable static site whose
`inspector.css` is a **byte-identical copy** of the old `web/src/styles.css`. It is there so
its parts can be lifted back without archaeology. One of them already was: the screenshot
canvas (`.canvas`, `.box`, `.box__readout`) survived the rewrite nearly intact, because
close, precise work on a single screen is exactly what it was good at and that job did not
change.

### Skeletons, not fake data

B2 is designed around data the backend does not report: durations, suite names, token spend,
re-plan provenance. (Launches were on that list and are not any more — see [Running the suite
from the UI](#running-the-suite-from-the-ui).) Most of the report survives that, because a
test's history is its
own runs — pass rate, trend, streak, and the newly-failing / newly-fixed / still-failing
deltas are all derived client-side in `web/src/report/derive.ts` from the one
`GET /api/execution-runs` the list already loads.

What cannot be derived renders as a **`<Pending>` panel** (`web/src/components/Pending.tsx`):
dashed and hatched, naming the exact wire field it waits on and pointing at
**[REPORTINGPLAN.md](REPORTINGPLAN.md)**, which specifies all of it. Rules:

- **Never a plausible number.** A report that invents a figure teaches you to distrust the
  figures that are real. This is the same distinction `SnapshotResult.tokenUsage` draws
  between null and zero.
- **Never styled as an error or a spinner.** Nothing failed and nothing is on its way; a
  pending panel is deliberately empty, and has to read that way.
- **Names are guardrails.** Where a derived figure is *close to* what B2 wanted but not the
  same question, it is named for what it actually is — `latestPerTest`, not `latestLaunch`,
  so no page can quietly present one as the other. The **ad-hoc** bucket is not a placeholder
  either: it is the bucket B2 designed for runs with no launch, and it is now what it was
  always meant to be — the runs somebody started themselves, beside the launches.
- Deleting a `<Pending>` is the entire migration when its field starts arriving — but a panel
  waiting on four fields of which two now arrive gets **narrowed, not deleted**. A panel that
  quietly stops naming what is still missing is the same lie as an invented figure.

## Visualizing runs

`POST /api/execution-runs` is written by `test-library` after every run, pass or fail;
`GET /api/execution-runs` and `/{id}` read it back for `/launches` and `/runs/{id}` in the
web UI. Runs are **history** — once reported a run never changes, so the frontend hooks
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

`samples/e2e-tests` is the M1 proof: `login.test.md` planned against the
repository and executed through Appium. It needs a device, the backend, an
`OPENROUTER_API_KEY` and My Demo App installed, so it is **excluded from
`./gradlew build`** and run explicitly:

```bash
./gradlew :samples:e2e-tests:e2eTest
./gradlew :samples:e2e-tests:e2eTest -Dagentic.tags=smoke   # tag selection
```

Run config lives in `samples/e2e-tests/src/test/resources/agentic-test.properties`
(`appName`, `appVersion`, `cap.*`), every key overridable by env var in UPPER_SNAKE —
`APP_VERSION` is how CI names the build actually on the device. The Markdown never names
an app or version; that is what keeps a test version-agnostic.

Tests are JUnit + Appium on this machine. The backend's run-time role is serving the plan and,
if the run was started from the UI, having spawned the process — nothing more.

Full setup, curation notes and the "what a correct M1 looks like" checklist (cache hit on
re-run, ungroundable step, targeted re-plan) are in
**[samples/e2e-tests/README.md](samples/e2e-tests/README.md)**.

## Running the suite from the UI

**Run tests** on `/launches` starts the same suite the command above does. `POST /api/launches`
spawns `./gradlew :samples:e2e-tests:e2eTest` as a subprocess, exactly as `AppiumServerManager`
spawns the Appium server, and that is the whole of the backend's involvement in execution: the
suite discovers its own Markdown, loads its own tools through `ServiceLoader`, opens its own
Appium session, and reports over the routes it already used. Nothing about a run happens in the
backend or the browser.

The rejected design was the backend depending on `test-library` and driving its own Appium
session. It cannot work: a domain tool lives on the test suite's classpath with its SDK and its
credentials, so every `CALL_TOOL` step would break — quietly, since the plans naming those tools
are already stored and valid.

- `SUITE_PROJECT_DIR` — where to run it. Defaults to the nearest ancestor of the working
  directory that holds a `gradlew`, because `./gradlew :backend:run` puts the backend's working
  directory at `backend/` (the same reason `DATA_DIR` lands in `backend/data`), and taking that
  literally would break the button for the documented way of starting the backend. Wherever it
  points, the wrapper is checked *before* spawning, so a misconfiguration reads as one.
- `SUITE_GRADLE_TASK` — default `:samples:e2e-tests:e2eTest`.
- The tag box maps to `-Dagentic.tags`, so what runs from the button and what runs from a
  terminal are selected the same way. Blank means all, and is passed as no flag at all.

**Three guards, all 409, and all about one device.**

1. One suite at a time.
2. Not while a device session is open — and, symmetrically, no device session while a suite is
   running. `DeviceSessionService` holds a real driver on the same phone; a capture taken during
   a run photographs whatever screen the test was on, and lands looking like a good capture.
3. `SUITE_PROJECT_DIR` must be able to hold a build.

`POST /api/launches/{id}/stop` kills it. A hung suite holds the device, and the way out of that
must not be restarting the backend.

### Launches, and why a run without one is not a bug

The launch entity is [REPORTINGPLAN.md](REPORTINGPLAN.md) §1, landed as `V7__launches.sql` (§1
says V6; V6 went to model settings first). Its rules are that plan's: `sequence` is minted
server-side per app version, and `execution_runs.launch_id` is **nullable permanently** — a
suite run from a terminal or an IDE is ad-hoc and always will be, which is why `/launches` still
groups those by day below the real launches. `AgenticConfig` reads the id from
`AGENTIC_LAUNCH_ID`, env only: a launch id is never authored, and a stale one in a properties
file would attach runs to somebody else's launch.

**No verdict is stored.** `passed`/`failed` are counted from the runs on every read, so the two
cannot disagree, and a launch being polled mid-suite is a running tally rather than a wrong
final score.

What *is* stored is what only the spawner knows, and it is deliberately beyond §1: `finished_at`,
`exit_code` and `failure`. An empty run list cannot distinguish "the suite crashed during the
Gradle build" from "the tag selection matched nothing", and that difference is the entire
diagnostic value of pressing the button. `LaunchState` is derived from those three columns
rather than from live process state, so it reads the same after a restart:

| | means |
| --- | --- |
| `RUNNING` | spawned, no exit recorded |
| `EXITED` | `exitCode` says how; zero with no runs is usually a selection that matched nothing |
| `FAILED_TO_START` | never got as far as a command line — `failure` says why |
| `UNKNOWN` | it started, then the backend watching it stopped (`closeOrphans` at boot) |

`UNKNOWN` is not a failure. The runs it produced are still its runs; what is missing is only how
the process ended.

The suite's output is drained into a bounded tail — the pipe has to be read or the child wedges
— and shown **only for a launch that produced no runs**, since that is the only case where it is
the answer. `SuiteLauncherTest` and `LaunchServiceTest` cover all of this against `/bin/sh`
rather than Gradle: single occupancy, the exit code, the tail, killing a hung child, per-version
numbering, and the ad-hoc path continuing to work untouched.

## Commit messages

Keep them to a single short subject line. No body/extended description, no
`Co-Authored-By` trailer, no generated-with footer.

## Tests

```bash
./gradlew test                      # all modules
./gradlew :backend:test             # backend only
```
