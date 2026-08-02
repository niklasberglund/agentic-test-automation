import { useRef, useState, type FormEvent } from "react";
import { Link } from "react-router-dom";
import { useRuns } from "../api/runs";
import { useLaunch, useLaunches, useStartLaunch, useStopLaunch } from "../api/launches";
import { Pending } from "../components/Pending";
import { Spinner } from "../components/Spinner";
import { VersionPicker, useAppVersionSelection } from "../components/VersionPicker";
import { ago, displayName } from "../report/derive";
import type { LaunchSummary, RunSummary } from "../api/types";

/**
 * Test run history — an accordion whose rows expand to their runs — and the button that starts one.
 *
 * "Test run" is what the UI calls a **launch**, which is what the API and the DB call it; the
 * entity is unchanged and the routes still say `/launches`.
 *
 * Two kinds of row live here, and the difference is real rather than transitional:
 *
 * - A **launch**, one invocation of the suite, started from the control below. The backend spawns
 *   the Gradle task; the suite reports its runs carrying the launch id it was handed.
 * - An **ad-hoc** run, reported by a suite somebody started themselves, with no invocation to
 *   attach to. B2 anticipated that bucket for single tests run from an IDE, and it is permanent:
 *   a run from a terminal has no launch and never will. Those are still grouped by day.
 */
export function LaunchesPage() {
  const runs = useRuns();
  const launches = useLaunches();

  const adHoc = (runs.data ?? []).filter((run) => !run.launchId);
  const byDay = new Map<number, RunSummary[]>();
  for (const run of [...adHoc].sort((a, b) => b.createdAt - a.createdAt)) {
    const date = new Date(run.createdAt);
    date.setHours(0, 0, 0, 0);
    const day = date.getTime();
    const list = byDay.get(day);
    if (list) list.push(run);
    else byDay.set(day, [run]);
  }
  const days = [...byDay.entries()].sort((a, b) => b[0] - a[0]);
  const all = runs.data ?? [];

  return (
    <main className="page">
      <div className="page__head">
        <h1>Test runs</h1>
        <span className="meta">
          {all.length} run{all.length === 1 ? "" : "s"} recorded
        </span>
      </div>

      <StartLaunch />

      <Pending title="Missing test run columns" needs={["suiteName", "durationMs"]} inline>
        A test run knows when it started, what it selected and how its runs went, but not how long
        any of them took or which suite they came from — so there is no duration column and no
        suite grouping inside a test run.
      </Pending>

      {(runs.isLoading || launches.isLoading) && <p className="status">Loading…</p>}

      {all.length === 0 && (launches.data ?? []).length === 0 && (
        <p className="hint">
          Nothing has run yet. Press <b>Run tests</b> above, or run the suite yourself with{" "}
          <span className="mono">./gradlew :samples:e2e-tests:e2eTest</span> — the test library
          reports either way.
        </p>
      )}

      <div className="launches" style={{ marginTop: 14 }}>
        {(launches.data ?? []).map((launch, index) => (
          <LaunchGroup key={launch.id} launch={launch} defaultOpen={index === 0} />
        ))}
        {days.map(([day, dayRuns]) => (
          <DayGroup key={day} day={day} runs={dayRuns} defaultOpen={false} />
        ))}
      </div>
    </main>
  );
}

/**
 * Start the suite on the backend's machine.
 *
 * The tag box maps onto `-Dagentic.tags`, the same selection a terminal run would pass, so what
 * runs here and what runs by hand are the same thing selected the same way.
 */
function StartLaunch() {
  const selection = useAppVersionSelection();
  const [tags, setTags] = useState("");
  const start = useStartLaunch();

  function submit(event: FormEvent) {
    event.preventDefault();
    if (!selection.versionId) return;
    start.mutate({ appVersionId: selection.versionId, tags: tags.trim() || undefined });
  }

  return (
    <form className="capture" onSubmit={submit}>
      <div className="capture__row">
        <span className="eyebrow">Run</span>
        <VersionPicker selection={selection} />
        <input
          className="inline__input"
          value={tags}
          onChange={(event) => setTags(event.target.value)}
          placeholder="tags (optional, e.g. smoke)"
          aria-label="Tag selection"
        />
        <button
          type="submit"
          className="btn btn--primary"
          disabled={start.isPending || !selection.versionId}
        >
          {start.isPending ? (
            <>
              <Spinner />
              Starting…
            </>
          ) : (
            "Run tests"
          )}
        </button>
      </div>

      <p className="capture__msg">
        {start.isError ? (
          <span className="status--error">{message(start.error)}</span>
        ) : (
          <span className="hint">
            The backend runs the suite on its own machine, against the device plugged in there.
            One suite at a time, and not while a capture session is open — they share the device.
          </span>
        )}
      </p>
    </form>
  );
}

/**
 * A 409 here is the operator's to resolve — "a device session is open", "a test run is running" —
 * and `RequestFailed` already carries the backend's own sentence, so print it as it came.
 */
function message(error: unknown): string {
  return error instanceof Error ? error.message : String(error);
}

function LaunchGroup({ launch, defaultOpen }: { launch: LaunchSummary; defaultOpen: boolean }) {
  const running = launch.state === "RUNNING";
  // A live launch opens itself: the runs landing one by one are the thing worth watching, and
  // making someone click to see them defeats the point of starting it from here.
  const [open, setOpen] = useState(defaultOpen || running);
  // Only the expanded launch is polled for its runs; the row itself keeps up through the list.
  const detail = useLaunch(open ? launch.id : undefined);
  const stop = useStopLaunch();
  const runs = detail.data?.runs ?? [];
  const landed = useLanded(runs, running);

  return (
    <div className={`launch${open ? " launch--open" : ""}${running ? " launch--live" : ""}`}>
      <button type="button" className="launch__row" onClick={() => setOpen(!open)}>
        <span className="launch__caret" aria-hidden="true">
          ▸
        </span>
        <span className="launch__id">
          {running && <span className="launch__live-dot" aria-hidden="true" />}#{launch.sequence}
        </span>
        {/*
          Keyed on the tally so a new run remounts it and replays the beat. Without that the
          number changes under a poll nobody is watching and the page looks static while the
          suite is working.
        */}
        <span
          key={launch.passed + launch.failed}
          className={`launch__res${running ? " launch__res--bumped" : ""}`}
        >
          <span className="ok">● {launch.passed}</span> <span className="bad">● {launch.failed}</span>
        </span>
        <span className="launch__meta">
          {running ? "running" : ago(launch.startedAt)}
          {launch.tagSelection ? ` · tags: ${launch.tagSelection}` : ""}
        </span>
        <span className="launch__stats">
          <span>{outcome(launch)}</span>
        </span>
      </button>

      {open && (
        <div className="launch__body">
          <div className="launch__note">
            <span className="hint">{explain(launch, runs.length)}</span>
            {running && (
              <>
                {" "}
                <button
                  type="button"
                  className="btn btn--danger-soft"
                  disabled={stop.isPending}
                  onClick={() => stop.mutate(launch.id)}
                >
                  Stop
                </button>
              </>
            )}
          </div>

          <ol className="runs">
            {runs.map((run) => (
              <RunRow key={run.id} run={run} landed={landed.has(run.id)} />
            ))}
          </ol>

          {running && runs.length === 0 && (
            <div className="launch__waiting">
              <span>waiting for the first test to report</span>
              <span className="launch__waiting-bar" aria-hidden="true" />
            </div>
          )}

          {/*
            The tail is the only account of a launch that ended without reporting a run, so it is
            shown exactly then — printing a Gradle log under a launch that worked would bury the
            runs, which are the answer whenever there are any.
          */}
          {runs.length === 0 && (detail.data?.outputTail ?? []).length > 0 && (
            <pre className="launch__output">{(detail.data?.outputTail ?? []).join("\n")}</pre>
          )}
        </div>
      )}
    </div>
  );
}

/** What the *process* did — a different question from whether the tests passed. */
function outcome(launch: LaunchSummary): string {
  if (launch.state === "RUNNING") return "in progress";
  if (launch.state === "FAILED_TO_START") return "did not start";
  if (launch.state === "UNKNOWN") return "outcome unknown";
  return launch.exitCode === 0 ? "exited cleanly" : `exited ${launch.exitCode}`;
}

function explain(launch: LaunchSummary, runCount: number): string {
  if (launch.state === "FAILED_TO_START" || launch.state === "UNKNOWN") {
    return launch.failure ?? "the suite could not be started";
  }
  if (launch.state === "RUNNING") {
    return runCount === 0
      ? "The suite is starting — Gradle has to build before the first test reports."
      : "Running; runs appear here as each test reports.";
  }
  if (runCount === 0) {
    return launch.exitCode === 0
      ? "The suite exited cleanly without running a test — usually a tag selection that matched nothing."
      : "The suite exited before reporting any run. Its output is below.";
  }
  return launch.trigger ?? "";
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
              <RunRow key={run.id} run={run} />
            ))}
          </ol>
        </div>
      )}
    </div>
  );
}

/**
 * Which of these runs arrived while the page was open, so only those animate in.
 *
 * The first poll of a launch already in flight brings back everything reported before anyone
 * was looking; animating that would be a flourish over history. Seeding the set on the first
 * response and only counting later arrivals keeps the motion honest — it marks a run landing,
 * not a query resolving. A settled launch is skipped entirely.
 */
function useLanded(runs: RunSummary[], running: boolean): Set<string> {
  const seen = useRef<Set<string> | null>(null);
  const landed = useRef(new Set<string>());

  if (!running) return EMPTY;
  if (seen.current === null) {
    seen.current = new Set(runs.map((run) => run.id));
  } else {
    for (const run of runs) {
      if (!seen.current.has(run.id)) {
        seen.current.add(run.id);
        landed.current.add(run.id);
      }
    }
  }
  return landed.current;
}

const EMPTY: Set<string> = new Set();

function RunRow({ run, landed = false }: { run: RunSummary; landed?: boolean }) {
  return (
    <li>
      <Link className={`run${landed ? " run--landed" : ""}`} to={`/runs/${run.id}`}>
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
              <b>failed at {run.failedStepId ?? "an unknown step"}</b> · of {run.stepCount} steps
            </>
          )}
        </span>
        <span className="run__right">
          <span>{ago(run.createdAt)}</span>
        </span>
      </Link>
    </li>
  );
}
