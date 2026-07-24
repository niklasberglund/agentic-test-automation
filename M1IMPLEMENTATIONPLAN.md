# Agentic UI-Testing Framework — Implementation Plan (M1)

## Context

Greenfield project (this repo is empty — single initial commit). Goal: a framework where UI tests are written in **natural language** and executed deterministically. An agentic **planner** (Claude, server-side) grounds NL test steps against a curated **element/view repository** and emits a plan in a structured **JSON DSL**; a Kotlin **executor** runs that DSL via Appium. Plans are **cached** so repeat runs cost zero LLM calls; failures trigger re-planning (self-healing). A **crawler** populates the repository from a running app; a **React web frontend** manages it.

Decisions already confirmed with the user:
- **Stack**: Kotlin backend (Ktor) + React/TS frontend; Kotlin test library; Gradle multi-module monorepo.
- **Planner lives in the backend** — owns Claude API calls, plan cache, element repo. Test library fetches plans over HTTP. `ANTHROPIC_API_KEY` stays server-side.
- **Crawler**: Kotlin CLI on the machine with device/emulator + Appium; web-triggered jobs are M2.
- **This session implements Milestone 1** — a thin vertical slice: minimal versions of all components running one NL test end-to-end against a sample app. M2–M4 are recorded as future scope only.

## Architecture (M1 slice)

```mermaid
flowchart LR
    subgraph dev["Developer machine (M1 runtime)"]
        T["test-library<br/>Markdown @TestFactory"] -->|Appium HTTP| A["Appium +<br/>emulator + app"]
        C["crawler-cli<br/>crawl snapshot"] -->|reads UI| A
    end
    subgraph be[":backend (Ktor + SQLite)"]
        P["Planner<br/>ClaudeClient + validation"]
        R[("Element repo<br/>+ Plan cache")]
        P --- R
    end
    T -->|"POST /api/plans/resolve<br/>POST /api/execution-runs"| be
    C -->|"POST .../snapshots"| be
    W["web/ (Vite+React)"] -->|CRUD| be
    P -->|"anthropic-java<br/>(cache miss only)"| CL["Claude API<br/>claude-opus-4-8"]
```

The plan cache is the economics: `resolve` hits return a stored plan with **zero** Anthropic calls; only new/changed tests or a changed repo fingerprint reach Claude.

## Monorepo layout

```
├── settings.gradle.kts / build.gradle.kts / gradle/libs.versions.toml
├── core-model/        # :core-model — shared DTOs + Plan JSON DSL schema (kotlinx-serialization only)
├── backend/           # :backend — Ktor + Exposed + Flyway + anthropic-java
│   └── .../backend/{Application.kt, db/, repo/, planner/, api/}
├── crawler-core/      # ScreenCapture, LocatorSynthesizer, ViewFingerprint, BackendUploader
├── crawler-cli/       # Clikt CLI: `crawl snapshot` (M1)
├── test-library/      # MarkdownTestParser, @TestFactory, JUnit5 extension, PlanClient, Executor, LocatorResolver, driver/UiDriver.kt
├── samples/e2e-tests/ # *.test.md files + one-line @TestFactory reference (the M1 proof test)
└── web/               # Vite + React + TS (npm project, not a Gradle module)
```

Dependency rules: `:core-model` has no Ktor/Appium/Anthropic deps (it is the wire contract). `:test-library` → `:core-model` + appium java-client + ktor-client + junit-api + commonmark-java (Markdown parsing) + a YAML lib for front-matter, never `:backend`. The planner's structured-output POJOs are separate Jackson-annotated classes in `:backend` (the Anthropic Java SDK derives the JSON schema via Jackson); backend maps POJO → shared `Plan` DTO.

## Domain model & persistence

Entities: **App**, **AppVersion** (views/elements scoped per version), **View** (slug, semantic description, structural fingerprint, screenshot/pageSource blob refs, source CRAWLER/MANUAL, status), **Element** (slug, description, kind BUTTON/INPUT/…, bounding box), **Locator** (strategy ACCESSIBILITY_ID/RESOURCE_ID/UIAUTOMATOR/XPATH/…, value, priority, health stats), **Transition** (table exists from M1, populated M2), **TestDefinition** (testKey slug, NL name + steps), **Plan** (cacheKey unique, planJson, status ACTIVE/INVALIDATED/FAILED, repoFingerprint, model, promptVersion, generation), **ExecutionRun** (PASSED/FAILED/HEALED, failure context refs), **StepResult** (usedLocatorId → feeds locator health).

- **Persistence**: SQLite (WAL) for M1 — zero infra. Postgres switch is scheduled for M2 when the job queue introduces concurrent writers. ORM: **Exposed**; **Flyway** from day one with dialect-neutral SQL.
- **Blobs** (screenshots, page sources): files under `data/blobs/<sha256>`, referenced by hash, served via `GET /api/blobs/{hash}` — not DB blobs.
- **Repo fingerprint** = sha256 of a canonical serialization of ACTIVE views/elements/locators (sorted slugs, stable field order, volatile fields excluded). Basis for plan-cache keying.

## Planner (backend)

**M1: single-shot structured output** over rendered repo context (one app version's repo fits easily in context; cheaper/faster/more testable than a tool loop). Agentic tool-use replanning with vision is M3.

Claude call (`ClaudeClient.kt`) — API shapes verified against current SDK docs:
- `com.anthropic:anthropic-java:2.34.0`, `AnthropicOkHttpClient.fromEnv()`, model `claude-opus-4-8`, `.thinking(ThinkingConfigAdaptive.builder().build())`, `maxTokens(16000L)`.
- **Output is the Plan JSON DSL** (see below) — a documented, versioned JSON domain-specific language for describing deterministic test execution. It is the single canonical artifact: what Claude emits, what the cache stores (`planJson`), what `/api/plans/resolve` returns, and what the executor consumes. The planner never emits prose or code — only DSL JSON.
- **Structured output** is how we make Claude emit valid DSL: typed `.outputConfig(PlanPojo.class)` → `StructuredMessageCreateParams<PlanPojo>`; the response's text block exposes the parsed POJO (`typed.text()` returns `PlanPojo`), which the backend maps to the shared `Plan` DTO and serializes to the DSL JSON. `@JsonPropertyDescription` on every POJO field is the DSL spec expressed to Claude (e.g. targetElementRef: "MUST be an exact `view.element` slug from the ELEMENT REPOSITORY; never invent one"). The JSON schema the SDK derives from the POJO *is* the DSL's machine-checkable grammar.
- **Prompt caching**: `.systemOfTextBlockParams(...)` with two blocks — (1) stable planner instructions, (2) rendered element-repo context with `CacheControlEphemeral` on it (breakpoint on the last stable block). Varying test intent goes in the user turn after the cached prefix. `RepoContextRenderer` must be byte-deterministic (sorted iteration, no timestamps). Log `usage().cacheReadInputTokens()` from day one. Opus 4.8's minimum cacheable prefix is 4096 tokens — small M1 repos may silently not cache; acceptable, the plan cache is the real economics.
- **Validation before storing**: every `targetElementRef` resolves to an ACTIVE element; TYPE_TEXT targets must be INPUT kind. Invalid → one retry with validation errors appended to the user turn; second failure → 422. This is the main defense against hallucinated targets.

### Plan JSON DSL

The DSL is the contract between planner, cache, and executor. It is defined once in `:core-model` as kotlinx-serialization types (`Plan.kt`) and mirrored by the backend's Jackson POJO (`PlanPojo`) used for structured output. `schemaVersion` participates in the cache key, so a DSL revision auto-invalidates stale plans.

Kotlin definition (`:core-model/Plan.kt`):
```kotlin
@Serializable data class Plan(val schemaVersion: Int, val testKey: String, val appVersionId: String, val steps: List<PlanStep>)
@Serializable data class PlanStep(
  val id: String, val description: String,
  val action: Action,               // TAP, TYPE_TEXT, CLEAR_TEXT, SCROLL_TO, SWIPE,
                                    // PRESS_BACK, HIDE_KEYBOARD, WAIT_FOR_VIEW, ASSERT
  val targetElementRef: String? = null,   // "view.element" slug into the repo
  val inputData: String? = null,          // for TYPE_TEXT
  val assertion: Assertion? = null,        // for ASSERT
  val expectedViewAfter: String? = null)   // view slug the step should land on
@Serializable data class Assertion(val kind: AssertionKind,  // VISIBLE, NOT_VISIBLE, TEXT_EQUALS, TEXT_CONTAINS, ENABLED
  val targetElementRef: String? = null, val expected: String? = null)
```

Canonical DSL instance (this is exactly what Claude emits, the cache stores, and the executor runs):
```json
{
  "schemaVersion": 1,
  "testKey": "user-can-log-in-with-valid-credentials",
  "appVersionId": "av_01H...",
  "steps": [
    { "id": "s1", "description": "enter username", "action": "TYPE_TEXT",
      "targetElementRef": "login.username_field", "inputData": "standard_user" },
    { "id": "s2", "description": "enter password", "action": "TYPE_TEXT",
      "targetElementRef": "login.password_field", "inputData": "secret_sauce" },
    { "id": "s3", "description": "tap the login button", "action": "TAP",
      "targetElementRef": "login.login_button", "expectedViewAfter": "products" },
    { "id": "s4", "description": "products list is shown", "action": "ASSERT",
      "assertion": { "kind": "VISIBLE", "targetElementRef": "products.list" } }
  ]
}
```

`resolvedElements` (locators for each referenced slug) is returned *alongside* the DSL by `/api/plans/resolve`, not embedded in it — the DSL stays a pure, portable execution script keyed only by repo slugs.

**Cache key & invalidation**:
```
cacheKey = sha256(normalize(nlName + nlSteps) | appVersionId | repoFingerprint | planSchemaVersion | promptVersion | model)
```
- Hit: `POST /api/plans/resolve` returns the ACTIVE plan, zero LLM cost.
- Miss (new/edited test, repo change → new fingerprint, prompt/schema bump): generate, validate, store, return; superseded plans kept for history.
- **Self-healing**: on a reported failure, the library requests a heal replan (`generation+1`, failure context in the user turn); the healed plan replaces the ACTIVE plan for that cacheKey. Heal attempts bounded client-side (default 2); a passing retry marks the run `HEALED` (loud warning; `healAttempts=0` for CI-gate mode).
- Manual invalidation endpoint (`DELETE /api/plans/{id}`).

## Test authoring — Markdown, not code

Test cases are authored as **Markdown files** (`*.test.md`), not Kotlin. Markdown *is* the natural-language surface: an H1 title, ordered/unordered list items as steps, and a `## Verify` (or `## Then`) heading whose bullets become assertions. **M1 targets a single app**, so neither `app` nor `appVersion` is authored in the Markdown — both come from the runner's config (one configured `appId`; the `appVersion` under test supplied by CI from the build on the emulator). This keeps a test pure version-agnostic NL and avoids editing files on each release. The version still exists in the system — plans are grounded per `AppVersion` and `appVersionId` is in the cache key — but the runner injects it, the author never does. Optional YAML front-matter is limited to `tags` — a free-form list used for **test selection** (e.g. run only `smoke` in a fast CI gate, or the `auth` suite locally). Front-matter is optional; a file with none is fine. In M1 the runner reads tags into JUnit `@Tag`s on each `DynamicTest` so standard JUnit/Gradle tag filtering (`--tests`, `includeTags`) works with no bespoke machinery. (Multi-app support is a later milestone; when it lands, an `app` key returns to front-matter — see future milestones.)

Example `samples/e2e-tests/login.test.md`:
```markdown
---
tags: [smoke, auth]
---
# User can log in with valid credentials

1. enter username "standard_user" into the login form
2. enter password "secret_sauce"
3. tap the login button

## Verify
- the products list screen is shown
```

Parsing → identity:
- H1 = the NL test name. `testKey` = slug of the H1 (falling back to the filename); it is the stable cache/identity key, so renaming the file is safe but editing the H1 or steps changes `testKey`/`nlSteps` and re-plans (as intended).
- Ordered/unordered items before `## Verify` are **steps**; items under `## Verify`/`## Then` are **verification steps** (the planner emits `ASSERT`/`WAIT_FOR_VIEW` for them). The parser is intentionally thin — it does not interpret step text; the whole NL string is handed to the planner. A commonmark-java parser walks the AST (no regex line-munging).
- The `.md` file is the authoring source of truth; `TestDefinition` in the backend is a persisted mirror (name + steps + testKey) for history/inspection, refreshed on each resolve.

## Kotlin test runtime (`:test-library`)

The library discovers and runs the Markdown files; there is no per-test Kotlin. **Tests execute entirely as JUnit 5 running against Appium on the developer/CI machine — never through the web app or the backend.** A single JUnit 5 **`@TestFactory`** (`AgenticMarkdownTests`, shipped by the library and referenced once in `:samples:e2e-tests`) globs a configured directory for `*.test.md`, parses each with `MarkdownTestParser`, and emits one `DynamicTest` per file — so CI still gets native per-test JUnit reporting, names, and `AssertionFailedError`s, while authors touch only Markdown. The backend's sole role at run time is serving the plan over HTTP; the web app has no execution role at all (it manages the repository). (A thin `crawl`-style CLI runner is a trivial M-later add for non-JUnit CI; the `@TestFactory` covers M1.)

- Config via `agentic-test.properties`/env: backendUrl, testsDir (default `src/test/resources/tests`), appId (the single M1 app), **appVersion (the version under test — always run config, never authored)**, appiumUrl, capabilities, healAttempts.
- Driver lifecycle (`AgenticExtension`, JUnit 5): one AndroidDriver (uiautomator2) for the factory run; app reset (terminate + activate) before each dynamic test; failure screenshot/page-source capture.
- Per-test flow (unchanged from the DSL design): parse `.md` → `PlanClient.resolve(nlName, steps, app/version)` returns `{plan (DSL JSON), resolvedElements}` → `Executor` runs the DSL steps → `LocatorResolver` tries locators in priority order (explicit waits: 5s primary, 2s fallbacks), records which worked → `PlanClient.reportRun()` always (feeds locator health) → on failure with heal attempts left: heal replan, restart app, re-execute the whole plan (mid-plan resume is M3).
- `WAIT_FOR_VIEW`/`expectedViewAfter`: wait for the view's anchor elements (top healthiest locators); assertions throw `AssertionFailedError` for native JUnit reporting.
- `UiDriver` is an interface from M1 (Appium the only impl) → M4 multi-platform SPI.

## Crawler (M1)

- **`:crawler-core`**: `ScreenCapture` (page source + screenshot + element extraction from uiautomator2 XML: clickable/editable/checkable/scrollable nodes or non-empty content-desc/text), `LocatorSynthesizer` (candidates in preference order: accessibility id → unique resource-id → UiSelector text → absolute XPath at priority 99), `ViewFingerprint` (sha256 of structural skeleton — classes + resource-ids + tree shape, text/bounds stripped).
- **`crawl snapshot`** (interactive, Clikt): connect to running app, prompt for view name, capture, `POST /api/app-versions/{id}/snapshots` (multipart: xml + png + elements JSON); backend dedups by fingerprint. Manual naming/labeling happens in the web UI (LLM labeling can slip to M2).

## Backend API surface (M1)

```
GET/POST  /api/apps, /api/apps/{id}/versions
GET       /api/app-versions/{id}/fingerprint
GET/POST  /api/app-versions/{id}/views ; GET/PATCH/DELETE /api/views/{id}
GET/POST  /api/views/{id}/elements     ; GET/PATCH/DELETE /api/elements/{id}
POST/PATCH/DELETE /api/elements/{id}/locators
GET       /api/blobs/{sha256}
POST      /api/app-versions/{id}/snapshots
POST      /api/plans/resolve            # → {plan, planId, fromCache, resolvedElements}
POST      /api/plans/{id}/heal
GET       /api/plans?testKey= ; DELETE /api/plans/{id}
POST      /api/execution-runs
```
M1 auth: none (localhost). Bearer token is M3.

## Web frontend (M1, read-mostly)

Vite + React + TS, react-router, TanStack Query. App/version picker → Views list (thumbnails, element counts) → View detail: screenshot with **bounding-box overlays** (scaled absolute divs), element table, inline rename/description editing — the one write path M1 needs, since crawler snapshots arrive unnamed.

## Build order (each step leaves the repo runnable)

1. Gradle skeleton + `:core-model` (Plan JSON DSL schema + serialization round-trip tests, incl. a fixed DSL fixture that must deserialize/re-serialize byte-stably)
2. `:backend`: SQLite/Flyway/Exposed, repo CRUD, snapshot ingest + fingerprint dedup, blob storage
3. `:crawler-core` + `crawl snapshot` CLI
4. `web/`: views list + view detail with overlays + rename
5. Backend planner: `RepoContextRenderer`, `ClaudeClient`, validation, cache, `/api/plans/resolve` + `/heal`. **Spike first (~30 min): the typed `outputConfig(Class)` + `systemOfTextBlockParams` cache_control combination in one small main()**; fallback is manual `JsonOutputFormat` schema + Jackson parse of the text block.
6. `:test-library`: `MarkdownTestParser`, `@TestFactory` + `AgenticExtension`, PlanClient, Executor, LocatorResolver, run reporting, simple heal loop
7. `samples/e2e-tests`: `login.test.md` + the one-line `@TestFactory` reference + README covering full local setup

## Verification

**Runnable in this session (no device, no API key needed):**
- `./gradlew build` green across all modules; `npm run build` in `web/`.
- `:core-model`: Plan JSON round-trip tests.
- `:backend` integration tests (Ktor test host + temp SQLite): repo CRUD; snapshot ingest dedups identical fingerprints; fingerprint is stable across element reorder and changes on element edit; planner tests with a **faked ClaudeClient interface**: cache hit returns `fromCache=true` without invoking the client, validation rejects a plan referencing a nonexistent element slug (one retry then 422), heal bumps generation and swaps the ACTIVE plan.
- `:crawler-core` unit tests: element extraction + locator synthesis from checked-in uiautomator2 XML fixtures; ViewFingerprint invariant to text/bounds changes, sensitive to structure changes.
- `:test-library` unit tests: `MarkdownTestParser` against checked-in `*.test.md` fixtures (H1 → testKey slug, ordered items → steps, `## Verify` bullets → verification steps, optional YAML front-matter → `tags` only (no `app`/`appVersion` keys in M1); malformed files fail with a clear error, not a silent empty test); Executor against a fake `UiDriver` (records calls, can be scripted to fail a step → heal path exercised).

**Requires the user's machine (documented as a README checklist, not run here):** JDK 21, Node 20+, Android emulator (API 34), Appium 2 + uiautomator2 driver, Sauce Labs My Demo App (RN) APK, `ANTHROPIC_API_KEY` in backend env.
1. `./gradlew :backend:run` → `GET /api/apps` returns `[]`.
2. Create app/version; `crawl snapshot` through login → products → detail; name elements in web UI.
3. Run sample test → one Anthropic call in backend logs (model, cacheReadInputTokens, step count), green JUnit.
4. Re-run → green, `fromCache=true`, no API call.
5. Negative: archive the login button → re-run → valid alternative plan or clear 422 "cannot ground step" (silent wrong plans are the failure mode to reject).
6. Heal: corrupt the login button's primary locator → step fails → heal replan → pass via fallback locator or clean FAILED report with screenshot.

## Future milestones (recorded, not in scope now)

- **M2**: multi-app support (an `app` key returns to Markdown front-matter; today's single-`appId` config generalizes), Postgres + docker-compose, autonomous BFS crawler + transitions, crawler daemon + web-triggered jobs (`FOR UPDATE SKIP LOCKED` queue), LLM labeling with review, app-version repo copy-forward.
- **M3**: vision-grounded heals (failure + expected-view screenshots as image blocks), agentic tool-use replanner, locator-health feedback loop, plan inspector + run history UI, mid-plan resume, auth, committed plan-cache for backend-less CI.
- **M4**: `UiDriver` → first-class SPI (`:driver-appium` extracted, `:driver-playwright`; platform-tagged locator strategies). iOS via the existing Appium driver is the cheap first proof.

## Risks

- **Fingerprint stability** is load-bearing (dedup + cache invalidation): dynamic content can explode views/thrash the cache. Mitigate with normalization and by keying the plan cache off *curated* repo content, not raw page-source hashes. Expect tuning.
- **Semantically wrong but valid plans** pass validation; caught at runtime by `expectedViewAfter` + heal loop. Accepted for M1.
- **Prompt-cache fragility**: nondeterministic context rendering silently zeroes hits — log `cacheReadInputTokens` from day one. (The plan cache, not the prompt cache, is the primary economics.)
- **SQLite concurrency**: don't ship the M2 job queue on SQLite; the Postgres switch is scheduled at that boundary.
- **Appium flakiness**: settle-waits, `disableWindowAnimation`, per-class driver reuse.
- **Heal masking regressions**: `HEALED` status surfaced loudly; `healAttempts=0` for CI gates.
