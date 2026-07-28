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
- `ANTHROPIC_API_KEY` — required only for the planner routes (`/api/plans/*`); the
  client is built from env at startup via `AnthropicOkHttpClient.fromEnv()`

## API surface

`/api/apps`, `/api/apps/{id}/versions`, `/api/app-versions/{id}/views`,
`/api/app-versions/{id}/snapshots`, `/api/views/{id}`, `/api/views/{id}/elements`,
`/api/elements/{id}`, `/api/elements/{id}/locators`, `/api/blobs/{hash}`,
`/api/plans`, `/api/plans/resolve`, `/api/plans/{id}/heal`, `/api/execution-runs`,
`/api/device-sessions` (+ `/{id}` and `/{id}/capture`).

There is no `/api/views` collection route — a 404 there is expected.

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

## Commit messages

Keep them to a single short subject line. No body/extended description, no
`Co-Authored-By` trailer, no generated-with footer.

## Tests

```bash
./gradlew test                      # all modules
./gradlew :backend:test             # backend only
```
