import { useState } from "react";
import { Link } from "react-router-dom";
import { useRuns } from "../api/runs";
import { Pending } from "../components/Pending";
import { ago, displayName } from "../report/derive";
import type { RunSummary } from "../api/types";

/**
 * Launch history — an accordion whose rows expand to their runs.
 *
 * With no launch entity in the backend (REPORTINGPLAN.md §1), every run reported so far is
 * an **ad-hoc** run: one the suite produced without saying which invocation it belonged to.
 * B2 anticipated that bucket for single tests run from an IDE; today it holds everything,
 * which is an accurate picture of the backend rather than a placeholder for one.
 *
 * Runs are still grouped, just by day instead of by launch — enough to keep a long history
 * navigable without implying a grouping the data does not support.
 */
export function LaunchesPage() {
  const runs = useRuns();
  const all = runs.data ?? [];

  const byDay = new Map<number, RunSummary[]>();
  for (const run of [...all].sort((a, b) => b.createdAt - a.createdAt)) {
    const date = new Date(run.createdAt);
    date.setHours(0, 0, 0, 0);
    const day = date.getTime();
    const list = byDay.get(day);
    if (list) list.push(run);
    else byDay.set(day, [run]);
  }
  const days = [...byDay.entries()].sort((a, b) => b[0] - a[0]);

  return (
    <main className="page">
      <div className="page__head">
        <h1>Launches</h1>
        <span className="meta">
          {all.length} run{all.length === 1 ? "" : "s"} recorded
        </span>
      </div>

      <Pending
        title="No launches yet"
        needs={["launchId", "suiteName", "durationMs", "tags"]}
      >
        A launch is one invocation of the suite, and the backend does not model it — so
        every run below is <b>ad-hoc</b>: reported on its own, with no invocation, duration
        or tag selection attached. Grouping here is by day, which is a real axis rather than
        a stand-in for one.
      </Pending>

      {runs.isLoading && <p className="status">Loading runs…</p>}

      {all.length === 0 && (
        <p className="hint">
          No runs recorded yet. Run the suite with{" "}
          <span className="mono">./gradlew :samples:e2e-tests:e2eTest</span> — the test library
          reports every run back here.
        </p>
      )}

      <div className="launches" style={{ marginTop: 14 }}>
        {days.map(([day, dayRuns], index) => (
          <DayGroup key={day} day={day} runs={dayRuns} defaultOpen={index === 0} />
        ))}
      </div>
    </main>
  );
}

function DayGroup({
  day,
  runs,
  defaultOpen,
}: {
  day: number;
  runs: RunSummary[];
  defaultOpen: boolean;
}) {
  const [open, setOpen] = useState(defaultOpen);
  const passed = runs.filter((run) => run.status === "PASSED").length;
  const failed = runs.length - passed;

  return (
    <div className={`launch${open ? " launch--open" : ""}`}>
      <button type="button" className="launch__row" onClick={() => setOpen(!open)}>
        <span className="launch__caret" aria-hidden="true">
          ▸
        </span>
        <span className="launch__id launch__id--adhoc">◌ ad-hoc</span>
        <span className="launch__res">
          <span className="ok">● {passed}</span> <span className="bad">● {failed}</span>
        </span>
        <span className="launch__meta">{new Date(day).toLocaleDateString()}</span>
        <span className="launch__stats">
          <span>
            {runs.length} run{runs.length === 1 ? "" : "s"}
          </span>
        </span>
      </button>

      {open && (
        <div className="launch__body">
          <ol className="runs">
            {runs.map((run) => (
              <li key={run.id}>
                <Link className="run" to={`/runs/${run.id}`}>
                  <span className={`badge badge--${run.status === "PASSED" ? "ok" : "bad"}`}>
                    {run.status}
                  </span>
                  <span className="run__test">
                    <span className="nm">{displayName(run.testKey)}</span>
                    <span className="suite">{run.testKey}</span>
                  </span>
                  <span className="run__note">
                    {run.status === "PASSED" ? (
                      `clean · ${run.stepCount}/${run.stepCount} steps`
                    ) : (
                      <>
                        <b>failed at {run.failedStepId ?? "an unknown step"}</b> · of{" "}
                        {run.stepCount} steps
                      </>
                    )}
                  </span>
                  <span className="run__right">
                    <span>{ago(run.createdAt)}</span>
                  </span>
                </Link>
              </li>
            ))}
          </ol>
        </div>
      )}
    </div>
  );
}
