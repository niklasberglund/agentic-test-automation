import type { ReactNode } from "react";
import { Link } from "react-router-dom";
import { useRuns } from "../api/runs";
import { useViews } from "../api/hooks";
import { useTools } from "../api/tools";
import { DayChart } from "../components/Meters";
import { Pending } from "../components/Pending";
import { PlanFailureBanner } from "../components/PlanFailures";
import { useAppVersionSelection } from "../components/VersionPicker";
import {
  ago,
  commonFailingStep,
  displayName,
  latestPerTest,
  toDayBuckets,
  toDeltas,
  toTestCases,
  type Delta,
} from "../report/derive";

/**
 * The ten-second answer: is it OK right now, and where do I look.
 *
 * Strictly a summary-and-routing layer — no filters, nothing configurable, everything links
 * to the page that owns the detail. The moment this page grows a control it stops being the
 * thing you glance at.
 */
export function DashboardPage() {
  const runs = useRuns();
  const { versionId } = useAppVersionSelection();
  const views = useViews(versionId);
  const tools = useTools(versionId);

  const all = runs.data ?? [];
  const cases = toTestCases(all);
  const deltas = toDeltas(cases);
  const latest = latestPerTest(cases);
  const buckets = toDayBuckets(all);

  const total = latest.passed + latest.failed;
  const rate = total > 0 ? Math.round((latest.passed / total) * 100) : 0;
  const flaky = cases.filter((test) => test.flaky);

  if (runs.isLoading) {
    return (
      <main className="page">
        <p className="status">Loading runs…</p>
      </main>
    );
  }

  if (all.length === 0) {
    return (
      <main className="page">
        <h1>Dashboard</h1>
        <p className="sub" style={{ marginBottom: 20 }}>
          The ten-second answer. Nothing to answer with yet.
        </p>
        {/* Before the hint, not after it: a suite whose tests all failed to plan produces no
            runs at all, so "no runs recorded" is exactly what that looks like from here. The
            banner is the difference between "nobody has run it" and "it ran and could not be
            planned". */}
        <PlanFailureBanner />
        <p className="hint">
          No runs recorded. Run the suite with{" "}
          <span className="mono">./gradlew :samples:e2e-tests:e2eTest</span> — the test library
          reports every run back here, and this page fills itself in from that history.
        </p>
      </main>
    );
  }

  return (
    <main className="page">
      <h1>Dashboard</h1>
      <p className="sub" style={{ marginBottom: 20 }}>
        The ten-second answer. Everything here links to the page that owns the details —
        nothing here has filters.
      </p>

      {/* Above the verdict, because it is not part of it: a test that could not be planned is
          neither passed nor failed and appears in none of the counts below. */}
      <PlanFailureBanner />

      {/* B2 puts the latest *launch* here. There is no launch, so this is the latest result
          of each test case — the same number whenever the suite last ran end to end, and
          named differently so it can never be mistaken for the other thing. */}
      <div className={`verdict verdict--${latest.failed > 0 ? "bad" : "ok"}`}>
        <div>
          <span className="verdict__id">
            latest result per test case
            {latest.newest ? ` · newest run ${ago(latest.newest.createdAt)}` : ""}
          </span>
          <h2>
            <span className="ok">{latest.passed} passed</span> ·{" "}
            <span className="bad">{latest.failed} failed</span>
          </h2>
          <span className="verdict__line">
            {cases.length} test cases · {all.length} runs recorded · {rate}% of tests currently
            green
          </span>
        </div>
        <div className="verdict__go">
          <Link className="btn" to="/launches">
            open runs →
          </Link>
        </div>
      </div>

      <Pending title="Not a test run verdict" needs={["durationMs"]} inline>
        This is the latest result of each test, which is not the same as the latest test run: a
        single test run on its own still counts here. Test runs themselves are on{" "}
        <Link to="/launches">Test runs</Link>, and there is no “in 2m 54s” on either — nothing
        reports how long a run took.
      </Pending>

      <div className="cols cols--3" style={{ marginTop: 14 }}>
        <div className="card attn__card attn__card--new">
          <h3>✗ Newly failing</h3>
          {deltas.newlyFailing.length === 0 && (
            <p className="attn__none">nothing broke since its last run</p>
          )}
          {deltas.newlyFailing.map((delta) => (
            <AttnItem
              key={delta.test.testKey}
              delta={delta}
              why={
                <>
                  passed, then <b>failed at {delta.test.latest.failedStepId ?? "an unknown step"}</b>{" "}
                  · {ago(delta.test.latest.createdAt)}
                </>
              }
            />
          ))}
        </div>

        <div className="card attn__card attn__card--fixed">
          <h3>✓ Newly fixed</h3>
          {deltas.newlyFixed.length === 0 && <p className="attn__none">nothing recovered</p>}
          {deltas.newlyFixed.map((delta) => (
            <AttnItem
              key={delta.test.testKey}
              delta={delta}
              why={
                <>
                  failed at {delta.previous?.failedStepId ?? "a step"} → <b>passed</b> ·{" "}
                  {delta.test.latest.stepCount} steps clean
                </>
              }
            />
          ))}
        </div>

        <div className="card attn__card attn__card--still">
          <h3>≈ Still failing</h3>
          {deltas.stillFailing.length === 0 && <p className="attn__none">nothing outstanding</p>}
          {deltas.stillFailing.map((delta) => (
            <AttnItem
              key={delta.test.testKey}
              delta={delta}
              why={
                <>
                  <b>
                    {delta.test.streak} run{delta.test.streak === 1 ? "" : "s"} straight
                  </b>{" "}
                  at {commonFailingStep(delta.test) ?? "an unknown step"}
                </>
              }
            />
          ))}
        </div>
      </div>

      <div className="cols cols--wide">
        <div className="card">
          <h3 className="card__head">
            Results per day
            <Link to="/analytics">analytics →</Link>
          </h3>
          <DayChart buckets={buckets} height={90} />
          <p className="card__note">
            {buckets.length} day{buckets.length === 1 ? "" : "s"} with runs · {all.length} runs
            total. Days are the axis because test runs are not reported.
          </p>
        </div>

        <div className="card">
          <h3 className="card__head">At a glance</h3>
          <div className="glance">
            <Link to="/tests">
              <span className="ic" aria-hidden="true">
                ⚡
              </span>
              <span>
                <span className="v">
                  {flaky.length} flaky test{flaky.length === 1 ? "" : "s"}
                </span>
                <span className="lbl">
                  {flaky.length > 0
                    ? flaky
                        .slice(0, 2)
                        .map((test) => test.testKey)
                        .join(" · ")
                    : "no test has changed verdict twice"}
                </span>
              </span>
              <span className="arr">→</span>
            </Link>

            <Link to="/repository">
              <span className="ic" aria-hidden="true">
                ▣
              </span>
              <span>
                <span className="v">
                  {views.data?.length ?? 0} views ·{" "}
                  {(views.data ?? []).reduce((sum, view) => sum + (view.elementCount ?? 0), 0)}{" "}
                  elements
                </span>
                <span className="lbl">the repository plans are grounded against</span>
              </span>
              <span className="arr">→</span>
            </Link>

            <Link to="/repository/tools">
              <span className="ic" aria-hidden="true">
                ⚒
              </span>
              <span>
                <span className="v">{tools.data?.length ?? 0} domain tools</span>
                <span className="lbl">registered by the suite's last resolve</span>
              </span>
              <span className="arr">→</span>
            </Link>
          </div>

          <Pending title="Token spend tile" needs={["planInputTokens", "planFromCache"]} inline>
            B2 puts plan-cache hit rate and token spend here, beside pass rate. Planning spend
            is measured on every resolve and written to the backend log, but never stored.
          </Pending>
        </div>
      </div>
    </main>
  );
}

function AttnItem({ delta, why }: { delta: Delta; why: ReactNode }) {
  return (
    <Link className="attn__item" to={`/tests/${encodeURIComponent(delta.test.testKey)}`}>
      <span className="nm">{displayName(delta.test.testKey)}</span>
      <span className="why">{why}</span>
    </Link>
  );
}
