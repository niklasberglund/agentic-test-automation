# Design proposals — test-report UI

Six throwaway mockups for making the web app read like a test-report tool
(Allure and friends), plus lineage variants — each a self-contained static
site with fake data. Open `index.html` here for the picker, or each proposal
directly. No build, no dependencies — **temporary**: all but one get scrapped.

> **Status: B2 was picked and is implemented in `web/`.** The proposals are kept as
> the record of what was considered and why. One folder is not a proposal at all:
> **[I — Inspector](proposal-i-inspector/)** is a snapshot of the design B2 replaced,
> preserved so its elements can be lifted back out without archaeology. The backend
> work B2 still needs is specified in
> **[REPORTINGPLAN.md](../REPORTINGPLAN.md)**, not here.

| | Concept | Borrows | Distinctive |
| --- | --- | --- | --- |
| **I — Inspector** (`proposal-i-inspector/`) ✓ **preserved, not a proposal** | The web UI as it stood before B2: an inspector, not a dashboard. Hairline rectangles, coordinates in mono, one signal colour meaning "this is the element you are looking at". Dark. | Nothing — it is the shipped design, snapshotted at `5c69f18` | `inspector.css` is a **byte-identical copy of `web/src/styles.css`**, so the screenshot canvas, coordinate readouts, storyboard frames and typographic scale can be lifted straight back. Its own README says what the design was good at (close work on one screen) and what it wasn't (any aggregate at all) |
| **A — Suites** (`proposal-a-suites/`) | Closest to the Allure screenshot: icon rail, suite tree in a middle pane, test detail with steps and attachments on the right. Dark. | Allure's Suites view, status pills, marks (retry / known issue / flaky) | Test detail exposes what Allure can't: plan id, generation, cache hit, planning tokens, locator-attempt breakdown on the failing step |
| **B — Launchpad** (`proposal-b-launchpad/`) ★ **chosen direction, elaborated** | Analytics-first dashboard. A *launch* (one `e2eTest` invocation) is the unit; KPIs, 14-launch trend, suite health, launch history. Light. | ReportPortal launches, GitHub-checks-style summaries | Plan-cache hit rate and token spend are first-class KPIs next to pass rate. Now a full 7-page site: `tests.html` (test-case registry with pass rate, trend and plan generation across 14 launches), `test.html` (single case: result/duration chart, dependency panel, latest steps, failure capture, history) and `analytics.html` (30-launch stacked results, token spend per launch, suite duration trends, most-failed elements by locator health, and a re-plan log showing every generation bump and what moved) |
| **B2 — Dashboard** (`proposal-b2-dashboard/`) ★ **current** | Evolution of B (which stays frozen). Two structural changes from design discussion: a **delta-first dashboard** as the landing page — latest-launch verdict, "needs attention" columns (newly failing / newly fixed / still failing since the previous launch), miniature suite-health sparkline, glance row; strictly a summary-and-routing layer, no filters, everything links deeper. And **Runs merged into Launches**: launch history is an accordion whose rows expand to show their runs inline, plus an "ad-hoc" bucket for runs reported without a launch (single tests from an IDE — also today's backend reality, since no launch entity exists yet). | The dashboard answers "is it OK right now, and where do I look" in ten seconds; the five-page IA is Dashboard (now) / Launches (each execution) / Test cases (each test over time) / Analytics (trends and why) / Repository (ground truth) |
| **B3 — Drift** (`proposal-b3-drift/`) | B2-lineage variant — keeps B2's exact chrome (palette, topbar, cards, badges, inline-SVG charts) and five-page IA, same fake-data universe, but changes the organising principle from *results* to *repository drift*: the report answers "what moved under the plans, and is the repository still trustworthy ground truth?" Test results are present but subordinate. Nav is Dashboard / **Drift** / Test cases / Analytics / Repository. Light. | Everything B2 has, restyled around drift: the verdict card is a health summary (warn accent — drift is a warning, not a failure), the needs-attention columns are decaying locators / recent re-plans / stale views | The **drift log** (`index.html`) is the spine: a chronological accordion of re-plans (with the exact dependency diff and tokens), locator fallbacks (with streaks and health bars), curation, captures and invalidations. Plus a **plan-lineage panel** on `test.html` (every generation with its triggering diff, cache-key and dependency-fingerprint digests in mono), locator-health columns on `view.html`, freshness lines on the repository cards, and "no re-plan: dependency fingerprint intact — locator problem, not plan problem" verdicts on failing runs |

**Kept from the current web app** (per review): `run.html` gives every step of a
specific run its screenshot — repository frame with the target boxed for passing
steps, the unboxed device capture for the failing one — mirroring `RunDetailPage`'s
storyboard; and `view.html` keeps the inspector's bidirectional hover sync between
element rows and screenshot boxes (dimming the rest), including the dashed ignored
element. |
| **C — Storyboard** (`proposal-c-storyboard/`) | Frame-first. Each test is a filmstrip: one frame per step, repository screenshot with the target boxed for passing steps, the device capture (red, unboxed) for the failing one. Dark, matches the current repo UI's language. | The framework's own `RunDetailPage` storyboard, comic/timeline layouts | The report *is* the run; nothing else in the space can draw it because nothing else has the curated screenshots |
| **D — Timeline** (`proposal-d-timeline/`) | DevTools-performance-style swimlane Gantt. One row per test, steps as colored segments on a shared seconds axis, failures glow red; click a segment for the inspector below. Dark. | Chrome DevTools, Allure's Timeline, flame graphs | Makes duration and the *shape* of a run visible — the 18s SCROLL_TO failure is instantly the widest, reddest thing on the page |
| **E — Document** (`proposal-e-document/`) | A report meant to be read — or printed. Serif typography, masthead, verdict line, steps as numbered lists, failures as margin notes with captioned figures, run log and repository as appendices. Light. | Allure's PDF exports, academic papers, release notes | The only proposal whose output can be attached to a ticket or release as a document; print stylesheet included |
| **F — Board** (`proposal-f-board/`) | Triage-first kanban: Failing / Flaky / Passing columns, test cards with failure excerpts, mini storyboard strips and 8-launch trend dots. Light. | Trello, GitHub Projects, Allure's categories | Organised by *what needs a human* rather than by suite — the board a team would stand in front of |

## A-lineage variants

G and H keep A's exact chrome — dark theme, icon rail, pane layout, status pills,
mono accents — and change only the organising principle, since A's style was the
preferred base. Their views / view-detail / runs pages are A's, re-labelled.

| | Concept | Distinctive |
| --- | --- | --- |
| **G — Explorer** (`proposal-g-explorer/`) | Test-case-centric two-pane. Flat filterable case list (search, status/tag chips, per-case trend dots) left; wide detail right with tabs: **Steps / Storyboard / Plan / History**. | The Plan tab shows the Markdown, cache key and dependency fingerprint; the History tab answers "when did this start failing and did a re-plan coincide" without leaving the test |
| **H — Problems** (`proposal-h-problems/`) | Allure's *Categories* promoted to the main view: failures grouped by normalised error signature across launches, each with first/last seen, occurrence trend and a verdict (persistent, intermittent, element suspect). | The detail pane names the common thread — e.g. `checkout.submit_order` with its locator-health bar — and states *why no re-plan happened*: dependency fingerprint intact, a locator problem, not a plan problem |

All three use the same mock data: launch `e2eTest #42` of the sample suite
against My Demo App 1.0 — 8 tests, 5 passed / 3 failed, one plan generated
(6 016 tokens), one flaky, one known issue.

## Pages per proposal

Each proposal is a small site, not a single screen — the report pages plus the
two existing areas of the web UI, redrawn in the proposal's language and cross-
linked from its nav:

| Page | What it is |
| --- | --- |
| `index.html` | the report concept itself (suites / launch dashboard / storyboard) |
| `views.html` | the element-repository grid: app/version pickers, live device-session strip with **Capture view**, view cards with screenshots and element counts |
| `view.html` | view detail: screenshot canvas with numbered element boxes (dashed = ignored), slug/description/fingerprint digest, element list with locators and ignore/restore |
| `runs.html` | the flat execution-run history. A groups it by launch, B makes it a filterable table, C renders each run as a one-tick-per-step strip with failure-capture markers |

## The data-model gap this exposes

Today's `RunSummary` is flat (`planId`, `testKey`, status, timestamps). None of
these views is buildable without the test library reporting more:

- **Launch** — a new entity grouping the runs of one suite invocation
  (id, startedAt, app version, device, trigger, tag selection). All three
  proposals are organised around it.
- **Suite + test name** — today inferred from `testKey`; proposals assume
  explicit `suiteName` (the `.test.md` path) and `testName` (the H1).
- **Tags** — already in the Markdown front matter; needs to ride the run report.
- **Durations** — per run and per step.
- **Marks** — flaky / known-issue / muted (A and B show them; presumably
  curated in the UI, not reported).
- **Token usage on runs** — `SnapshotResult` already carries it for captures;
  planning spend would need the same treatment on the run row.

Sketched API shape (not implemented): `POST /api/launches`, runs gain
`launchId`, `suiteName`, `testName`, `tags[]`, `durationMs`; steps gain
`durationMs`.

**This gap is now specified rather than sketched.** See
[REPORTINGPLAN.md](../REPORTINGPLAN.md) for the schema, the API, the test-library
changes and the order to build them in. The B2 implementation in `web/` ships the
pages that depend on it as labelled skeletons — each one names the field it is
waiting for — rather than as fake data.
