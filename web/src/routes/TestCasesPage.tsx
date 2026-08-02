import { useState } from "react";
import { useNavigate } from "react-router-dom";
import { useRuns } from "../api/runs";
import { RateBar, TrendTicks } from "../components/Meters";
import { Pending } from "../components/Pending";
import { displayName, toTestCases, WINDOW } from "../report/derive";

type StatusFilter = "failing" | "flaky" | "passing";

/**
 * The registry: health across runs, not just the latest result.
 *
 * This is the page that most survives the missing launch entity, because a test's history is
 * its own runs and nothing else — pass rate, trend and streak are all derivable today.
 */
export function TestCasesPage() {
  const runs = useRuns();
  const navigate = useNavigate();
  const [query, setQuery] = useState("");
  const [filters, setFilters] = useState<Set<StatusFilter>>(
    new Set<StatusFilter>(["failing", "flaky", "passing"]),
  );

  const cases = toTestCases(runs.data ?? []);

  const toggle = (filter: StatusFilter) =>
    setFilters((current) => {
      const next = new Set(current);
      if (next.has(filter)) next.delete(filter);
      else next.add(filter);
      return next;
    });

  const shown = cases.filter((test) => {
    const matches = test.testKey.toLowerCase().includes(query.trim().toLowerCase());
    if (!matches) return false;
    if (test.latest.status === "FAILED") return filters.has("failing");
    if (test.flaky) return filters.has("flaky");
    return filters.has("passing");
  });

  return (
    <main className="page">
      <div className="page__head">
        <h1>Test cases</h1>
        <span className="meta">health across runs, not just the latest one</span>
      </div>

      <div className="toolbar">
        <input
          placeholder="Filter by test key…"
          value={query}
          onChange={(event) => setQuery(event.target.value)}
          aria-label="Filter test cases"
        />
        {(["failing", "flaky", "passing"] as StatusFilter[]).map((filter) => (
          <button
            key={filter}
            type="button"
            className={`chip${filters.has(filter) ? " chip--on" : ""}`}
            aria-pressed={filters.has(filter)}
            onClick={() => toggle(filter)}
          >
            {filter}
          </button>
        ))}
        <span className="toolbar__right">
          sorted by worst pass rate · window: {WINDOW} runs
        </span>
      </div>

      {runs.isLoading && <p className="status">Loading runs…</p>}

      {cases.length === 0 && !runs.isLoading && (
        <p className="hint">
          No runs recorded yet, so there are no test cases to report on. A test case appears
          here the first time the suite reports a run for it.
        </p>
      )}

      {cases.length > 0 && (
        <div className="card">
          <div className="table-scroll">
            <table>
              <thead>
                <tr>
                  <th>Test case</th>
                  <th>Latest</th>
                  <th>Pass rate · {WINDOW} runs</th>
                  <th>Trend</th>
                  <th>Runs</th>
                  <th>Steps</th>
                </tr>
              </thead>
              <tbody>
                {shown.map((test) => (
                  <tr
                    key={test.testKey}
                    className="row-link"
                    onClick={() => navigate(`/tests/${encodeURIComponent(test.testKey)}`)}
                  >
                    <td className="cell-key">
                      <span className="nm">{displayName(test.testKey)}</span>
                      <span className="suite">{test.testKey}</span>
                    </td>
                    <td>
                      <span
                        className={`badge badge--${test.latest.status === "PASSED" ? "ok" : "bad"}`}
                      >
                        {test.latest.status}
                      </span>
                      {test.flaky && <span className="badge badge--warn">flaky</span>}
                    </td>
                    <td>
                      <RateBar rate={test.passRate} />
                    </td>
                    <td>
                      <TrendTicks runs={test.trend} />
                    </td>
                    <td className="mono">{test.runs.length}</td>
                    <td className="mono">{test.latest.stepCount}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          {shown.length === 0 && (
            <p className="hint" style={{ marginTop: 10 }}>
              No test case matches those filters.
            </p>
          )}

          <Pending
            title="Missing columns"
            needs={["suiteName", "tags", "durationMs"]}
            inline
          >
            B2's registry also carries the suite file, tag chips and average duration. The
            Markdown parser knows all three; the run report does not send them.
          </Pending>
        </div>
      )}
    </main>
  );
}
