import { Link, useParams, useSearchParams } from "react-router-dom";
import { useViews } from "../api/hooks";
import { useRun } from "../api/runs";
import { Pending } from "../components/Pending";
import { StepFrame } from "../components/StepFrame";
import { ago, displayName } from "../report/derive";

export function RunDetailPage() {
  const { runId } = useParams<{ runId: string }>();
  const [params] = useSearchParams();
  const run = useRun(runId);

  // `?version=` overrides which repository the storyboard resolves against. A run
  // records the app version it planned for, but views can be deleted and a run can
  // outlive them — the override is what lets you point an old run at a fresh capture
  // instead of staring at empty frames.
  const versionId = params.get("version") ?? run.data?.appVersionId;
  const views = useViews(versionId);

  if (run.isLoading) {
    return (
      <main className="page">
        <p className="status">Loading run…</p>
      </main>
    );
  }

  if (run.isError || !run.data) {
    return (
      <main className="page">
        <p className="status status--error">
          Couldn't load this run. <Link to="/launches">Back to test runs</Link>
        </p>
      </main>
    );
  }

  const data = run.data;
  const viewBySlug = new Map((views.data ?? []).map((view) => [view.slug, view]));
  const failedIndex = data.steps.findIndex((step) => !step.passed);
  const failedStep = failedIndex >= 0 ? data.steps[failedIndex] : undefined;

  return (
    <main className="page">
      <div className="crumb">
        <Link to="/launches">test runs</Link> › ad-hoc ›{" "}
        <Link to={`/tests/${encodeURIComponent(data.testKey)}`}>{data.testKey}</Link>
      </div>

      <div className="title-row">
        <h1>{displayName(data.testKey)}</h1>
        <span className={`badge badge--${data.status === "PASSED" ? "ok" : "bad"}`}>
          {data.status}
        </span>
      </div>

      <div className="digest">
        <div className="digest__item">
          <span className="eyebrow">When</span>
          <span className="digest__value">
            {new Date(data.createdAt).toLocaleString()} · {ago(data.createdAt)}
          </span>
        </div>
        <div className="digest__item">
          <span className="eyebrow">Steps</span>
          <span className="digest__value">
            {data.steps.length} of {data.stepCount} attempted
          </span>
        </div>
        <div className="digest__item">
          <span className="eyebrow">Plan</span>
          <span className="digest__value">
            {data.planId} · gen {data.generation}
          </span>
        </div>
        <div className="digest__item">
          <span className="eyebrow">Model</span>
          <span className="digest__value">{data.model}</span>
        </div>
        <div className="digest__item">
          <span className="eyebrow">Duration</span>
          <span className="digest__value">not reported</span>
        </div>
      </div>

      <div className="card" style={{ marginBottom: 14 }}>
        <h3 className="card__head">
          Storyboard
          <span className="count">{data.steps.length} frames</span>
        </h3>
        <p className="sub" style={{ marginBottom: 12 }}>
          Passing frames are drawn from the <b>repository</b> — the curated screenshot of the
          view, target element boxed — because those steps did what the plan said. A failing
          frame is the <b>device capture</b> taken at the moment it failed, with no box: those
          coordinates describe the expected screen, which is not what was on the device.
        </p>

        {views.data && views.data.length === 0 && (
          <p className="hint">
            No views in this app version, so there are no screenshots to draw the run on.
          </p>
        )}

        <div className="storyboard">
          {data.steps.map((step, index) => (
            <StepFrame
              key={step.stepId}
              step={step}
              view={viewBySlug.get(step.targetElementRef?.split(".")[0] ?? "")}
              attempted={failedIndex < 0 || index <= failedIndex}
            />
          ))}
        </div>
      </div>

      <div className="card">
        <h3 className="card__head">Steps</h3>
        {data.steps.map((step) => (
          <div key={step.stepId} className={`step${step.passed ? "" : " step--failed"}`}>
            <span className={`dot dot--${step.passed ? "ok" : "bad"}`} aria-hidden="true" />
            <span className="step__id">{step.stepId}</span>
            <span className="step__action mono">{step.action}</span>
            <span>{step.description}</span>
            {(step.targetElementRef ?? step.toolRef) && (
              <span className="step__ref">{step.targetElementRef ?? step.toolRef}</span>
            )}
          </div>
        ))}

        {failedStep?.message && <p className="step__msg">{failedStep.message}</p>}

        <Pending title="Per-step timing" needs={["step_results.durationMs"]} inline>
          B2 shows how long each step took, which is what makes a slow locator lookup visible
          next to a fast one.
        </Pending>
      </div>
    </main>
  );
}
