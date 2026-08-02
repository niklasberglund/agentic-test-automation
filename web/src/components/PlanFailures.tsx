import { Link } from "react-router-dom";
import { usePlanFailures } from "../api/plans";
import type { StoredPlan } from "../api/types";
import { ago, displayName } from "../report/derive";

/**
 * Tests that could not be planned at all.
 *
 * Every other panel in this report is derived from execution runs, and a planning failure
 * produces none: the resolve is rejected, the suite errors out, and no run is ever reported.
 * Left at that it is the worst kind of gap — the test simply stops appearing, which reads like
 * nobody ran it rather than like something is wrong.
 *
 * This is not a `<Pending>`: the data exists and is real. It is styled as a failure because it
 * is one.
 */
export function PlanFailures({ limit }: { limit?: number }) {
  const failures = usePlanFailures();
  const all = failures.data ?? [];
  const shown = limit ? all.slice(0, limit) : all;

  return (
    <div className="card">
      <h3 className="card__head">
        Planning failures
        {limit && all.length > limit ? (
          <Link to="/analytics">all {all.length} →</Link>
        ) : null}
      </h3>

      {all.length === 0 ? (
        <p className="hint">
          Every test resolved to a plan. A failure here means the Markdown describes something
          the repository has no elements for — the resolve is rejected and the test never runs.
        </p>
      ) : (
        <div className="table-scroll">
          <table>
            <thead>
              <tr>
                <th>Test case</th>
                <th>When</th>
                <th>Why it could not be grounded</th>
              </tr>
            </thead>
            <tbody>
              {shown.map((failure) => (
                <tr key={failure.id}>
                  <td className="cell-key">
                    <Link to={`/tests/${encodeURIComponent(failure.testKey)}`}>
                      <span className="nm">{displayName(failure.testKey)}</span>
                      <span className="suite">{failure.testKey}</span>
                    </Link>
                  </td>
                  <td className="meta">{ago(failure.createdAt)}</td>
                  <td>
                    <span className="bad">{reason(failure)}</span>
                    <span className="meta"> · {failure.model}</span>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </div>
  );
}

/**
 * The stored error is written for whoever has to fix it and is long by design. The table shows
 * it whole rather than truncating: a grounding failure names the ref that did not resolve, and
 * that ref is the entire answer.
 */
function reason(failure: StoredPlan): string {
  return failure.error ?? "no reason recorded";
}

/** The one-line form for the dashboard: a count, or nothing at all when there is nothing wrong. */
export function PlanFailureBanner() {
  const failures = usePlanFailures();
  const all = failures.data ?? [];
  if (all.length === 0) return null;

  return (
    <div className="verdict verdict--bad" style={{ marginBottom: 14 }}>
      <div>
        <span className="verdict__id">could not be planned</span>
        <h2>
          <span className="bad">
            {all.length} test{all.length === 1 ? "" : "s"} never ran
          </span>
        </h2>
        <span className="verdict__line">
          {all.length === 1 ? "A test" : "These tests"} could not be grounded against the
          repository, so no plan was stored and no run was reported. Newest:{" "}
          {displayName(all[0].testKey)} · {ago(all[0].createdAt)}
        </span>
      </div>
      <div className="verdict__go">
        <Link className="btn" to="/analytics">
          why →
        </Link>
      </div>
    </div>
  );
}
