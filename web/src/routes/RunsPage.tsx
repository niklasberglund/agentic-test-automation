import { Link } from "react-router-dom";
import { useRuns } from "../api/runs";
import type { RunStatus } from "../api/types";
import { Rail } from "../components/Rail";
import { RunStatusBadge } from "../components/RunStatusBadge";

const RELATIVE = new Intl.RelativeTimeFormat(undefined, { numeric: "auto" });

/** Runs are read at a glance; an absolute timestamp makes you do arithmetic. */
function ago(at: number): string {
  const seconds = Math.round((at - Date.now()) / 1000);
  const [value, unit]: [number, Intl.RelativeTimeFormatUnit] =
    Math.abs(seconds) < 60
      ? [seconds, "second"]
      : Math.abs(seconds) < 3600
        ? [Math.round(seconds / 60), "minute"]
        : Math.abs(seconds) < 86400
          ? [Math.round(seconds / 3600), "hour"]
          : [Math.round(seconds / 86400), "day"];
  return RELATIVE.format(value, unit);
}

const SUBTITLE: Record<RunStatus, (failedStepId?: string | null) => string> = {
  PASSED: () => "clean",
  FAILED: (stepId) => (stepId ? `failed at ${stepId}` : "failed"),
};

export function RunsPage() {
  const runs = useRuns();

  return (
    <>
      <Rail />

      <main className="page">
        <div className="page__head">
          <h1 className="eyebrow">Runs</h1>
          <span className="count">{runs.data?.length ?? 0}</span>
        </div>

        {runs.isLoading && <p className="status">Loading runs…</p>}

        {runs.data?.length === 0 && (
          <p className="hint">
            No runs recorded yet. Run the suite with{" "}
            <span className="mono">./gradlew :samples:e2e-tests:e2eTest</span> — the test
            library reports every run back here.
          </p>
        )}

        <ol className="runs">
          {(runs.data ?? []).map((run) => (
            <li key={run.id}>
              <Link to={`/runs/${run.id}`} className="run">
                <RunStatusBadge status={run.status} />

                <span className="run__test">{run.testKey}</span>

                <span className="run__note mono">{SUBTITLE[run.status](run.failedStepId)}</span>

                <span className="run__steps count">{run.stepCount} steps</span>

                <time className="run__when count" dateTime={new Date(run.createdAt).toISOString()}>
                  {ago(run.createdAt)}
                </time>
              </Link>
            </li>
          ))}
        </ol>
      </main>
    </>
  );
}
