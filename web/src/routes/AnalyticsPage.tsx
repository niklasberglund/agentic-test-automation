import { Link } from "react-router-dom";
import { useRuns } from "../api/runs";
import { DayChart, RateBar } from "../components/Meters";
import { Pending } from "../components/Pending";
import { PlanFailures } from "../components/PlanFailures";
import { commonFailingStep, displayName, toDayBuckets, toTestCases } from "../report/derive";

/**
 * Trends, and why.
 *
 * This is the page the missing backend hits hardest: three of B2's five panels here are
 * about money and drift — token spend, cache hit rate, and every generation bump with what
 * moved — and none of that is stored. Those panels state what they need instead of showing
 * a number, which is the whole point of shipping the page now rather than later: the shape
 * of the report is reviewable, and the gaps are legible as gaps.
 */
export function AnalyticsPage() {
  const runs = useRuns();
  const all = runs.data ?? [];
  const cases = toTestCases(all);
  const buckets = toDayBuckets(all);

  const passed = all.filter((run) => run.status === "PASSED").length;
  const rate = all.length > 0 ? Math.round((passed / all.length) * 100) : 0;
  const flaky = cases.filter((test) => test.flaky);
  const failing = cases.filter((test) => test.latest.status === "FAILED");

  // Which step id fails most often, across every test. A crude stand-in for B2's
  // most-failed-elements table, which needs the element ref behind each failure
  // (REPORTINGPLAN.md §5) rather than just the step that stopped the run.
  const stepFailures = new Map<string, { count: number; tests: Set<string> }>();
  for (const run of all) {
    if (run.status !== "FAILED" || !run.failedStepId) continue;
    const key = `${run.testKey}:${run.failedStepId}`;
    const entry = stepFailures.get(key) ?? { count: 0, tests: new Set<string>() };
    entry.count++;
    entry.tests.add(run.testKey);
    stepFailures.set(key, entry);
  }
  const worstSteps = [...stepFailures.entries()]
    .sort((a, b) => b[1].count - a[1].count)
    .slice(0, 6);

  return (
    <main className="page">
      <div className="page__head">
        <h1>Analytics</h1>
        <span className="meta">
          {all.length} run{all.length === 1 ? "" : "s"} · {buckets.length} day
          {buckets.length === 1 ? "" : "s"} with activity
        </span>
      </div>

      <div className="kpis">
        <div className="kpi">
          <span className="kpi__label">Pass rate</span>
          <div className="kpi__value">{rate}%</div>
          <div className="kpi__sub">across all {all.length} recorded runs</div>
        </div>

        <div className="kpi">
          <span className="kpi__label">Plan cache hit rate</span>
          <div className="kpi__value kpi__value--pending">not reported</div>
          <div className="kpi__sub">needs planFromCache</div>
        </div>

        <div className="kpi">
          <span className="kpi__label">Token spend</span>
          <div className="kpi__value kpi__value--pending">not reported</div>
          <div className="kpi__sub">measured, logged, never stored</div>
        </div>

        <div className="kpi">
          <span className="kpi__label">Flaky tests</span>
          <div className="kpi__value">{flaky.length}</div>
          <div className="kpi__sub">
            {flaky.length > 0
              ? flaky
                  .slice(0, 2)
                  .map((test) => test.testKey)
                  .join(" · ")
              : "no test alternates verdict"}
          </div>
        </div>
      </div>

      <div className="cols cols--wide">
        <div className="card">
          <h3 className="card__head">Results per day</h3>
          <DayChart buckets={buckets} height={160} />
          <div className="legend">
            <span>
              <i style={{ background: "var(--ok)" }} />
              passed
            </span>
            <span>
              <i style={{ background: "var(--bad)" }} />
              failed
            </span>
            <span>days without runs are omitted, not drawn as zero</span>
          </div>
        </div>

        <div className="card">
          <h3 className="card__head">Where the tokens went</h3>
          <Pending
            title="Token spend per test run"
            needs={["planInputTokens", "planOutputTokens"]}
          >
            There are test runs to chart against now, but nothing to chart: both halves of B2's
            figure — planning spend and capture-naming spend — are measured at the moment they
            are incurred and then dropped. Capture naming at least rides back to the UI as a
            toast; neither is persisted.
          </Pending>
        </div>
      </div>

      <div className="cols cols--2">
        <div className="card">
          <h3 className="card__head">
            Worst test cases
            <Link to="/tests">all test cases →</Link>
          </h3>
          <div className="table-scroll">
            <table>
              <thead>
                <tr>
                  <th>Test case</th>
                  <th>Pass rate</th>
                  <th>Fails at</th>
                </tr>
              </thead>
              <tbody>
                {cases.slice(0, 6).map((test) => (
                  <tr key={test.testKey}>
                    <td className="cell-key">
                      <Link to={`/tests/${encodeURIComponent(test.testKey)}`}>
                        <span className="nm">{displayName(test.testKey)}</span>
                        <span className="suite">{test.testKey}</span>
                      </Link>
                    </td>
                    <td>
                      <RateBar rate={test.passRate} />
                    </td>
                    <td className="mono">{commonFailingStep(test) ?? "—"}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          {cases.length === 0 && <p className="hint">No runs recorded yet.</p>}
        </div>

        <div className="card">
          <h3 className="card__head">Most-failed steps</h3>
          <div className="table-scroll">
            <table>
              <thead>
                <tr>
                  <th>Test · step</th>
                  <th>Failures</th>
                </tr>
              </thead>
              <tbody>
                {worstSteps.map(([key, entry]) => (
                  <tr key={key}>
                    <td className="mono">{key}</td>
                    <td className="mono">{entry.count}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          {worstSteps.length === 0 && <p className="hint">Nothing has failed yet.</p>}

          <Pending title="By element, not by step" needs={["element-health route"]} inline>
            B2 ranks the <i>elements</i> whose locators are decaying, with a health bar per
            element — the thing you would actually go and re-capture. That needs an aggregate
            over step results joined through locators; computing it here would mean fetching
            every run's detail, which the runs list exists to avoid.
          </Pending>
        </div>
      </div>

      {/* Beside the re-plan log because they are the two halves of one story: what happened to
          the mapping between the Markdown and the repository. One moved; the other never got
          made. Only the second is stored today. */}
      <PlanFailures />

      <div className="card">
        <h3 className="card__head">Re-plan log</h3>
        <Pending title="Every generation bump, and what moved" needs={["plan_replans"]}>
          The determinism story is the most interesting thing this framework has to report —
          that curating an unrelated screen re-plans nothing, and that a re-plan names the
          element whose meaning changed. `PlannerService` computes the drift and logs it on
          every supersede. Persisting that log is the smallest change in REPORTINGPLAN.md and
          probably the highest-value one.
        </Pending>
      </div>

      {failing.length > 0 && (
        <p className="card__note" style={{ marginTop: 14 }}>
          {failing.length} test case{failing.length === 1 ? " is" : "s are"} currently failing.
        </p>
      )}
    </main>
  );
}
