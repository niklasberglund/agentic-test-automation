# Reporting plan — the backend B2 is waiting for

## Status

The web UI has been rebuilt in the **B2 — Dashboard** language (`design-proposals/proposal-b2-dashboard/`,
picked over eight alternatives). B2's five-page IA is Dashboard / Launches / Test cases /
Analytics / Repository, and it is organised around a **launch** — one invocation of the
suite — which the backend has no concept of.

**This document is the specification for that missing backend. None of it is implemented.**

The frontend ships anyway, because most of B2 works on data that already exists: runs
grouped by `testKey` give pass rates, trends, per-test history and the newly-failing /
newly-fixed / still-failing deltas. What is genuinely missing is rendered as a **labelled
skeleton** — a panel that names the field it is waiting for and points here — rather than as
fake data. Every skeleton in the UI has a row in the tables below, and vice versa.

The guiding rule, and the reason there are no placeholder numbers anywhere: a report that
invents a figure is worse than a report that admits it cannot compute one. `SnapshotResult.tokenUsage`
already draws exactly this distinction between *null* and *zero* (see AGENTS.md, "Reporting
what a call cost"), and this plan keeps it.

## What exists today

| | Where | Carries |
| --- | --- | --- |
| `execution_runs` | `V1__init.sql` | `id`, `plan_id`, `status`, `created_at` |
| `step_results` | `V1__init.sql`, `V3__failure_capture.sql` | `step_id`, `used_locator_id`, `passed`, `message`, failure blobs |
| `ReportRunRequest` | `core-model/Dtos.kt:367` | `planId`, `status`, `stepResults` |
| `ExecutionRunSummaryDto` | `core-model/Dtos.kt:394` | + `testKey`, `stepCount`, `failedStepId` |
| `locators.success_count` / `failure_count` | `V1__init.sql` | locator health, per locator, already fed by `used_locator_id` |

Note what is *derivable* from that and therefore needs nothing: a test's pass rate and trend
over its own run history, when it started failing, its latest failing step, and the whole
run storyboard. Those pages are live in the UI today.

Note also what is **logged but not stored**: `OpenRouterPlannerClient.kt:44` reads
`usage()` off every planner call and writes it to the log. Nothing persists it, so token
spend is unreportable even though it is measured.

---

## 1. The Launch entity — **landed**

Shipped as `V7__launches.sql` (V6 went to model settings first), `LaunchService`,
`launchRoutes` and `web/src/api/launches.ts`. Three deltas from what is written below:

- **The backend opens the launch, not the suite.** `POST /api/launches` *spawns* the suite
  (`SuiteLauncher`), because the launch exists to be started from the web UI — the timing rule
  is unchanged, the row still precedes the first test. A suite started by hand still reports
  ad-hoc, permanently.
- **Three process columns beyond the spec** — `finished_at`, `exit_code`, `failure`. The
  paragraph below is right that a *verdict* must not be stored, and it is not: `passed`/`failed`
  are still counted from the runs. These record something else, which only the spawner knows.
  An empty run list cannot tell "the Gradle build failed" from "the tag matched nothing", and
  once a button starts the suite, that is the difference the operator is looking at.
- **`device_name` was not built.** Nothing knows it: the suite picks up whatever `adb` offers.

Everything else — per-version `sequence` minted server-side, permanently nullable `launch_id`,
free-text `trigger` — landed as written. See AGENTS.md, "Running the suite from the UI".

**The unit B2 is organised around.** One `./gradlew :samples:e2e-tests:e2eTest` invocation
groups the runs it produced, so a verdict ("5 passed, 3 failed, 2m 54s") has something to
attach to and two consecutive launches can be diffed.

```sql
-- V6__launches.sql
CREATE TABLE launches (
    id             VARCHAR(64) NOT NULL PRIMARY KEY,
    app_version_id VARCHAR(64) NOT NULL,
    started_at     BIGINT      NOT NULL,
    trigger        VARCHAR(256),          -- the command line, or the CI job
    device_name    VARCHAR(128),
    tag_selection  VARCHAR(256),          -- what -Dagentic.tags asked for, if anything
    sequence       INTEGER     NOT NULL   -- the human-facing "#42", per app version
);
CREATE INDEX ix_launches_version ON launches (app_version_id, started_at);

ALTER TABLE execution_runs ADD COLUMN launch_id VARCHAR(64);
CREATE INDEX ix_execution_runs_launch ON execution_runs (launch_id);
```

Decisions worth not re-litigating:

- **`launch_id` is nullable, permanently.** A single test run from an IDE has no launch and
  never will. B2 anticipated this with its "ad-hoc" bucket, and the UI already renders it —
  today *every* run lands there, which is an honest picture of the current backend.
- **A launch stores no status and no `finished_at`.** Both are derivable from its runs, and
  a stored status is a lie the moment a suite is killed mid-way — the process that would
  have written "finished" is the one that died. The read model computes the verdict; an open
  launch is simply one whose newest run is old.
- **`sequence` is assigned by the backend**, per app version, at `POST /api/launches`. The
  client cannot number launches without a round trip anyway, and two machines running the
  suite concurrently must not both mint `#42`.
- **The trigger string is free text.** Trying to model "CI vs local vs cron" invites a
  taxonomy nobody maintains; the command line is what someone actually wants to read.

API:

```
POST /api/launches      → { id, sequence }     # called once at suite startup
GET  /api/launches?appVersionId=&limit=        # newest first, with a computed verdict
GET  /api/launches/{id}                        # + its runs
```

`POST` before the first test rather than after the last: a launch that only appears once the
suite finishes is invisible for the three minutes you most want to watch it.

**Unblocks:** the Launches page's real accordion (today: one ad-hoc bucket); the Dashboard's
verdict card (today: latest run, not latest launch); every "since #41" delta in the
needs-attention columns (today: computed against each test's own previous run, which is
close but not the same question).

## 2. Enriched run reports

Everything here is already known to the test library and simply not sent. `MarkdownTestParser`
has parsed the H1 and the front-matter tags since M1; the file path is the suite name.

```sql
-- V6__launches.sql, continued
ALTER TABLE execution_runs ADD COLUMN suite_name  VARCHAR(256);
ALTER TABLE execution_runs ADD COLUMN test_name   VARCHAR(256);
ALTER TABLE execution_runs ADD COLUMN tags        VARCHAR(256);   -- comma-separated
ALTER TABLE execution_runs ADD COLUMN duration_ms BIGINT;
ALTER TABLE step_results   ADD COLUMN duration_ms BIGINT;
```

```kotlin
// core-model/Dtos.kt — all nullable, so an older test-library keeps reporting successfully
data class ReportRunRequest(
    val planId: String,
    val status: RunStatus,
    val stepResults: List<StepResultReport>,
    val launchId: String? = null,
    val suiteName: String? = null,     // "tests/checkout.test.md"
    val testName: String? = null,      // the H1 — "User can complete checkout"
    val tags: List<String> = emptyList(),
    val durationMs: Long? = null,
)
```

- **`testKey` stays the identity.** `testName` is display only. Renaming the H1 already
  changes `testKey` and re-plans (AGENTS.md, "Test authoring"); nothing here should give the
  display name any authority it doesn't have.
- **Duration is device time**, measured by the runner around the executor — not including
  plan resolution, which is reported separately below. A run that spent nine seconds waiting
  for Claude did not take nine seconds of device time, and mixing them makes the "slowest
  suites" chart measure the wrong thing.
- **Every column is nullable and every DTO field defaulted**, because runs are history: rows
  written before this migration keep their nulls forever and the UI must render them. That is
  the same contract the `encodeDefaults = false` note in `web/src/api/types.ts` describes.

**Unblocks:** duration columns and the avg-duration KPI on Test cases and Test case detail;
the tag filter chips on Test cases; suite grouping and the suite-health table; the slowest-suites
chart on Analytics; per-step durations in the run storyboard.

## 3. Planning spend and cache outcome on the run

The economics B2 puts on the front page — "plan cache 7/8, 6 016 tokens" — is measured today
and thrown away.

```sql
ALTER TABLE execution_runs ADD COLUMN plan_from_cache   INTEGER;  -- null = not reported
ALTER TABLE execution_runs ADD COLUMN plan_input_tokens BIGINT;
ALTER TABLE execution_runs ADD COLUMN plan_output_tokens BIGINT;
ALTER TABLE execution_runs ADD COLUMN plan_cache_read_tokens BIGINT;
```

The path: `PlannerService` already knows both facts at `resolve` time. It returns them on
`ResolveResponse` (which today carries `fromCache` but no usage), and the runner passes them
straight back on `ReportRunRequest` — so the spend is attributed to the run that caused it.

- **`tokenUsage` is null, never zero, on a cache hit.** Same rule as captures, same reason:
  "this run was free" and "this run used no tokens" are different statements, and only one of
  them is a thing. The UI's token panels must render null as *"cache hit — no spend"*, not
  as `0`.
- **Attribute spend to the run, not the plan.** A plan is generated once and replayed; the
  cost belongs to the moment it was incurred, which is a run. Storing it on the plan row
  would make a 14-launch token chart impossible to build.

**Unblocks:** the Dashboard's cache/token line; the plan-cache and token-spend KPIs on
Launches and Analytics; the per-launch token chart; the "planned this launch — watch it"
entry in the newly-failing column.

## 4. Re-plan provenance

`PlannerService` already computes exactly what drifted when it supersedes a plan, and logs
it. Analytics wants that as a table: every generation bump, and what moved.

```sql
CREATE TABLE plan_replans (
    id           VARCHAR(64) NOT NULL PRIMARY KEY,
    plan_id      VARCHAR(64) NOT NULL,   -- the new generation
    superseded   VARCHAR(64) NOT NULL,
    test_key     VARCHAR(256) NOT NULL,
    reason       VARCHAR(1024) NOT NULL, -- "checkout.submit_order description edited"
    created_at   BIGINT      NOT NULL
);
```

This is provenance, so it is append-only and never joined to for correctness — nothing reads
it to decide anything. Deleting the table would cost history and nothing else.

**Unblocks:** the re-plan log on Analytics; the "no re-plan: dependency fingerprint intact —
this is a locator problem, not a plan problem" verdict on a failing test's detail page, which
is the single most useful sentence the report can print and currently cannot be computed.

## 5. Element-failure aggregate

B2's "most-failed elements" needs, per element, how often a step targeting it failed and how
many distinct tests are affected. `step_results.used_locator_id` gives locator health already;
what is missing is the join back to the element and an aggregate route rather than N+1 fetches
of run detail.

```
GET /api/app-versions/{id}/element-health?window=30
    → [{ elementRef, failures, affectedTests, successCount, failureCount }]
```

No new table — this is a query over `step_results` joined through `locators`. It is listed
separately only because the UI cannot fake it: computing it client-side means fetching every
run's detail, which is the one thing the runs list was deliberately designed to avoid (see
AGENTS.md: "three queries serve the whole list regardless of how many runs there are").

**Unblocks:** the most-failed-elements table on Analytics; the "weakest element" glance tile
on the Dashboard.

---

## Build order

Each step leaves the repo runnable and turns off exactly one set of skeletons.

~~1. **§2 enriched run reports.**~~ Still outstanding, and now the cheapest thing left: one
   migration, nullable columns, and the test library sending what it already knows. Turns on
   durations and suite grouping — the two fields the remaining `<Pending>` panels name.
~~2. **§1 the Launch entity.** — **done**, ahead of §2, because the UI trigger needed
   somewhere to report into. See the note at the top of §1 for what changed.~~
3. **§3 planning spend.** Threads `TokenUsage` through `ResolveResponse` → runner →
   `ReportRunRequest`. Turns on every token and cache-rate figure.
4. **§4 re-plan provenance** and **§5 element health**. Both are read-only additions serving
   Analytics and the test-detail verdict; neither blocks anything else.

## Testing notes

- The existing suites that pin the read model — `ExecutionRunReadTest`, `PlannerServiceTest`
  — are the ones to extend. In particular, a run reported *without* a launch must keep
  working exactly as it does now; that is the ad-hoc path and it is permanent, not a
  transition state.
- A launch whose suite died mid-way (runs exist, no closing signal) should be covered
  explicitly: the read model must produce a sensible verdict from partial runs rather than
  waiting for a `finished_at` that will never arrive.
- Nothing in this plan touches planning determinism. `PlanCacheKey` and
  `PlanDependencies.fingerprint` are unchanged — reporting is downstream of both, and a
  reporting field must never enter either. Adding one would re-plan every test the day it
  shipped, which is the `repoFingerprint` mistake AGENTS.md documents.
