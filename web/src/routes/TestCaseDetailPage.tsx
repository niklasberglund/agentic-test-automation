import { Link, useNavigate, useParams } from "react-router-dom";
import { useRun, useRuns } from "../api/runs";
import { RateBar, TrendTicks } from "../components/Meters";
import { Pending } from "../components/Pending";
import { ago, commonFailingStep, displayName, toTestCases, WINDOW } from "../report/derive";

/**
 * One test over time: the page that answers "when did this start failing, and did anything
 * in the repository move when it did".
 *
 * The second half of that question needs re-plan provenance the backend does not keep
 * (REPORTINGPLAN.md §4), so the panel that would answer it says so. The first half is
 * entirely derivable from this test's own runs.
 */
export function TestCaseDetailPage() {
  const { testKey } = useParams<{ testKey: string }>();
  const navigate = useNavigate();
  const runs = useRuns();

  const cases = toTestCases(runs.data ?? []);
  const test = cases.find((candidate) => candidate.testKey === testKey);

  // The newest run's steps, for the "latest run" panel. One extra request, and only here —
  // the list pages deliberately never fetch step detail.
  const latestRun = useRun(test?.latest.id);

  if (runs.isLoading) {
    return (
      <main className="page">
        <p className="status">Loading runs…</p>
      </main>
    );
  }

  if (!test) {
    return (
      <main className="page">
        <p className="status status--error">
          No runs recorded for this test. <Link to="/tests">Back to test cases</Link>
        </p>
      </main>
    );
  }

  const failedRuns = test.runs.filter((run) => run.status === "FAILED").length;
  const failingSince =
    test.latest.status === "FAILED" ? test.runs[test.streak - 1] : undefined;

  return (
    <main className="page">
      <div className="crumb">
        <Link to="/tests">test cases</Link> › {test.testKey}
      </div>

      <div className="title-row">
        <h1>{displayName(test.testKey)}</h1>
        <span className={`badge badge--${test.latest.status === "PASSED" ? "ok" : "bad"}`}>
          {test.latest.status}
        </span>
        {test.flaky && <span className="badge badge--warn">flaky</span>}
      </div>

      <div className="kpis">
        <div className="kpi">
          <span className="kpi__label">Pass rate · {WINDOW} runs</span>
          <div
            className="kpi__value"
            style={{ color: test.passRate < 50 ? "var(--bad)" : undefined }}
          >
            {test.passRate}%
          </div>
          <div className="kpi__sub">
            {test.runs.length - failedRuns} passed / {failedRuns} failed of {test.runs.length}
          </div>
        </div>

        <div className="kpi">
          <span className="kpi__label">Current streak</span>
          <div className="kpi__value">{test.streak}</div>
          <div className="kpi__sub">
            consecutive {test.latest.status.toLowerCase()} run{test.streak === 1 ? "" : "s"}
          </div>
        </div>

        <div className="kpi">
          <span className="kpi__label">
            {test.latest.status === "FAILED" ? "Failing since" : "Last run"}
          </span>
          <div className="kpi__value" style={{ fontSize: 16 }}>
            {ago((failingSince ?? test.latest).createdAt)}
          </div>
          <div className="kpi__sub">
            {test.latest.status === "FAILED"
              ? `at ${commonFailingStep(test) ?? "an unknown step"}`
              : `${test.latest.stepCount} steps clean`}
          </div>
        </div>

        <div className="kpi">
          <span className="kpi__label">Avg duration</span>
          <div className="kpi__value kpi__value--pending">not reported</div>
          <div className="kpi__sub">needs durationMs</div>
        </div>

        <div className="kpi">
          <span className="kpi__label">Plan</span>
          <div className="kpi__value" style={{ fontSize: 16 }}>
            gen {latestRun.data?.generation ?? "—"}
          </div>
          <div className="kpi__sub mono">{test.latest.planId}</div>
        </div>
      </div>

      <div className="cols cols--wide">
        <div className="card">
          <h3 className="card__head">Result history — oldest first</h3>
          <TrendTicks runs={test.trend} />
          <div style={{ marginTop: 12 }}>
            <RateBar rate={test.passRate} />
          </div>
          <p className="card__note">
            One tick per run. Duration is not reported, so the ticks cannot be sized by it the
            way B2 draws them.
          </p>
        </div>

        <div className="card">
          <h3 className="card__head">Did the plan move?</h3>
          <Pending title="Re-plan provenance" needs={["plan_replans", "dependencyFingerprint"]}>
            This is where the report should say either “dependency fingerprint intact — a
            locator problem, not a plan problem” or “re-planned at generation N because
            checkout.submit_order was re-described”. The planner computes exactly that when it
            supersedes a plan, and logs it; nothing stores it.
          </Pending>
        </div>
      </div>

      <div className="card" style={{ marginBottom: 14 }}>
        <h3 className="card__head">
          Latest run
          <Link to={`/runs/${test.latest.id}`}>full storyboard →</Link>
        </h3>

        {latestRun.isLoading && <p className="status">Loading steps…</p>}

        {latestRun.data && (
          <>
            <p className="sub" style={{ marginBottom: 10 }}>
              {latestRun.data.steps.length} of {latestRun.data.stepCount} steps attempted ·{" "}
              {ago(latestRun.data.createdAt)}
            </p>
            {latestRun.data.steps.map((step) => (
              <div key={step.stepId} className={`step${step.passed ? "" : " step--failed"}`}>
                <span className={`dot dot--${step.passed ? "ok" : "bad"}`} aria-hidden="true" />
                <span className="step__id">{step.stepId}</span>
                <span className="step__action mono">{step.action}</span>
                <span>{step.description}</span>
                {step.targetElementRef && (
                  <span className="step__ref">{step.targetElementRef}</span>
                )}
              </div>
            ))}
            {latestRun.data.steps.find((step) => !step.passed)?.message && (
              <p className="step__msg">
                {latestRun.data.steps.find((step) => !step.passed)?.message}
              </p>
            )}
          </>
        )}
      </div>

      <div className="card">
        <h3 className="card__head">History</h3>
        <div className="table-scroll">
          <table>
            <thead>
              <tr>
                <th>Result</th>
                <th>Failed at</th>
                <th>Steps</th>
                <th>Plan</th>
                <th>When</th>
              </tr>
            </thead>
            <tbody>
              {test.runs.map((run) => (
                <tr key={run.id} className="row-link" onClick={() => navigate(`/runs/${run.id}`)}>
                  <td>
                    <span
                      className={`badge badge--${run.status === "PASSED" ? "ok" : "bad"}`}
                    >
                      {run.status}
                    </span>
                  </td>
                  <td className="mono">{run.failedStepId ?? "—"}</td>
                  <td className="mono">{run.stepCount}</td>
                  <td className="mono">{run.planId}</td>
                  <td className="mono">{ago(run.createdAt)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </div>
    </main>
  );
}
