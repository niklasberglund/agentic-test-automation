# Sample e2e suite

The M1 proof: one natural-language test (`src/test/resources/tests/login.test.md`) planned by
Claude against the element repository and executed deterministically through Appium.

`E2eTests.kt` is the whole of the Kotlin — every `*.test.md` under
`src/test/resources/tests` becomes a JUnit `DynamicTest`. Adding a test means adding a
Markdown file.

```bash
./gradlew :samples:e2e-tests:e2eTest
```

The suite is excluded from `./gradlew build` (it needs a device, a backend and an app), so a
plain build never tries to run it.

## Prerequisites

1. **JDK 21+** and **Node 20+** (see the root [AGENTS.md](../../AGENTS.md) for the build).
2. **A real Android device** — this project targets physical devices only, no emulators.
   Developer options + USB debugging on, plugged in, and `adb devices` listing it as
   `device`.
3. **Appium 2** with the `uiautomator2` driver installed (`appium driver list --installed`).
   You do not need to start it: the backend starts one lazily and stops what it started.
4. **Sauce Labs My Demo App (Android)** installed on the device:
   ```bash
   adb install mda-2.2.0-25.apk   # github.com/saucelabs/my-demo-app-android/releases
   ```
   Package `com.saucelabs.mydemoapp.android` — this is what `cap.appPackage` in
   `src/test/resources/agentic-test.properties` points at. The React Native build
   (`…mydemoapp.rn`) is a different app with different resource ids; if you use it
   instead, change both capabilities and re-capture.
5. **`OPENROUTER_API_KEY`** exported for the backend process. Planning and element naming
   both need it; without it `/api/plans/resolve` cannot generate a plan.

## Setup, once

### 1. Start the backend

```bash
export OPENROUTER_API_KEY=sk-or-v1-...
./gradlew :backend:run
```

`GET http://localhost:8080/api/apps` returns `[]` on a fresh `backend/data/agentic.db`.

### 2. Create the app and version

`appName` / `appVersion` in `agentic-test.properties` are `My Demo App` / `1.0`, so create
exactly those — from the web UI (`cd web && npm run dev`, then **+ app** / **+ version** in
the rail) or over HTTP:

```bash
curl -X POST localhost:8080/api/apps \
  -H 'content-type: application/json' -d '{"name":"My Demo App"}'
curl -X POST localhost:8080/api/apps/{appId}/versions \
  -H 'content-type: application/json' -d '{"label":"1.0"}'
```

App creation is idempotent by name. If your device has a different build installed, change
`appVersion` here or pass `APP_VERSION=…` at run time rather than editing the Markdown —
the test is deliberately version-agnostic.

### 3. Capture the screens the test walks through

The planner can only ground a step against an element that exists in the repository, so
capture every screen the test touches: the **catalog** (its navigation menu open), the
**login** screen, and the catalog again as the post-login landing screen.

Easiest is the web UI: pick the app version, **Start session**, drive My Demo App by hand on
the device, and hit **Capture view** on each screen. With an API key set, elements arrive
named; otherwise rename them in the view detail page.

Or in batch from the CLI:

```bash
./gradlew :crawler-cli:installDist
./crawler-cli/build/install/crawl/bin/crawl snapshot \
  --app "My Demo App" --app-version 1.0 --view-name "login screen"
```

### 4. Curate

Open each view and check the element names read like the words a test author would use —
`login.username_field`, `login.login_button`, `catalog.product_list`. Those slugs are what
the planner is allowed to reference, and a step it cannot ground is a 422, not a guess.
Ignore the noise (labels inside buttons, decorative text) so it stays out of the prompt.

The steps in `login.test.md` are plain English, not slugs, but they only plan cleanly if the
screens they describe are in the repository. Adjust the Markdown to match what you captured
if your app build differs.

## Running

```bash
./gradlew :samples:e2e-tests:e2eTest
```

Select a subset by tag (`login.test.md` is tagged `smoke, auth`):

```bash
./gradlew :samples:e2e-tests:e2eTest -Dagentic.tags=smoke
```

JUnit dynamic tests cannot carry native `@Tag`s, hence the system property (or `AGENTIC_TAGS`)
rather than `includeTags`.

Or press **Run tests** on `/launches` in the web UI, which runs the same command on the
backend's machine and groups the runs it produces under a launch — the tag box is the same
`-Dagentic.tags`. The suite behaves identically either way; started from the UI it also
receives `AGENTIC_LAUNCH_ID`, which is the only difference. See AGENTS.md, "Running the suite
from the UI", for the guards (one suite at a time, and not while a capture session is open —
they share the device).

## Domain tools

`src/test/kotlin/com/agentictest/samples/tools/DeviceTools.kt` registers two, both via `adb`
and both non-destructive:

| ref | what it does |
| --- | --- |
| `device.battery_level` | reads the phone's charge — no parameters, the minimal example |
| `device.deep_link` | opens a URL as an incoming intent — one required parameter, `url` |

They are wired up by one line each in
`src/test/resources/META-INF/services/com.agentictest.test.tools.AgenticTool`. On the next run
they appear under **tools** in the web UI, scoped to the app version the suite resolved against;
before the first run that section is empty, because the backend only learns about a tool when
the suite tells it.

No `.test.md` here calls one yet — `adb` tools are the demonstration vehicle, not the point, and
a sample suite that mutates device state is a poor introduction. To try it, add a step in plain
English that the UI cannot satisfy ("open the deep link mydemoapp://catalog/1") and the planner
will ground it to `CALL_TOOL device.deep_link` with the URL as an argument. The full design is in
[AGENTS.md](../../AGENTS.md#custom-domain-tools); a real suite's tools reach whatever the app
under test controls, and carry that vendor's SDK as a dependency of this module.

## What a correct M1 looks like

The checks worth running once, in order:

1. **First run** — backend logs show one Anthropic call (model, `cacheReadInputTokens`, step
   count); the test goes green.
2. **Re-run** — green again, `fromCache=true` on the resolve, **no** Anthropic call. This is
   the economics of the whole design: a repeat run costs nothing.
3. **Unrelated curation changes nothing** — ignore an element on a screen the login test
   never touches. The next run is still `fromCache=true` with no Anthropic call. Curation
   must not disturb a plan that doesn't depend on what you curated.
4. **Touching a referenced element re-plans, and only that test** — edit the login button's
   description. The next run supersedes the plan and generates `generation 2`; the backend
   logs one line naming what drifted. The run after that is a cache hit again — a re-plan
   happens once, not every run.
5. **Ungroundable step is loud** — ignore the login button entirely and re-run. The re-plan
   has to ground on something else, so expect either a valid alternative plan or a clear
   422 "cannot ground step". A silently wrong plan is the failure mode this design rejects;
   if you see one, that is a bug worth filing.
6. **A broken locator is not a planning problem** — corrupt the login button's primary
   locator (edit its value in the UI). The plan is untouched and stays cached, because
   locators are not part of its dependency fingerprint. The run either recovers via a
   fallback locator or fails at that step. Nothing is re-planned; fix the locator.
7. **A failure is diagnosable from the UI** — with that locator still broken (delete every
   fallback so the step really cannot resolve), run and open the run under **runs**. The
   failing frame shows the screen *the device was actually on*, labelled "actual screen at
   failure", with a **page source** link beside it — not the repository's picture of the
   screen the plan expected. That distinction is the whole point: it is what separates "the
   element moved" from "the app never got here".

## Troubleshooting

| Symptom | Cause |
| --- | --- |
| `missing config 'appName'` | `agentic-test.properties` not on the test classpath, or the env override is empty |
| Suite passes instantly with 0 tests | No `*.test.md` found — `testsDir` is resolved against the Gradle project dir, i.e. `samples/e2e-tests` |
| 404 from `/api/plans/resolve` | The `appName`/`appVersion` pair does not exist in the repository — step 2 above |
| 422 "cannot ground step" | The step describes an element that is not in the repository (or is ignored). Capture or restore it |
| Appium "invalid address of the remote server" at connect | The device is not attached or the driver failed to start; check `adb devices` |
