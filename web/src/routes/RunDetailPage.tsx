import { Link, useParams, useSearchParams } from "react-router-dom";
import { useViews } from "../api/hooks";
import { useRun } from "../api/runs";
import { Rail } from "../components/Rail";
import { RunStatusBadge } from "../components/RunStatusBadge";
import { StepFrame } from "../components/StepFrame";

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
      <>
        <Rail />
        <p className="status">Loading run…</p>
      </>
    );
  }

  if (run.isError || !run.data) {
    return (
      <>
        <Rail />
        <p className="status status--error">
          Couldn't load this run. <Link to="/runs">Back to runs</Link>
        </p>
      </>
    );
  }

  const data = run.data;
  const viewBySlug = new Map((views.data ?? []).map((view) => [view.slug, view]));
  const failedIndex = data.steps.findIndex((step) => !step.passed);

  return (
    <>
      <Rail>
        <Link to="/runs" className="back">
          ← runs
        </Link>
      </Rail>

      <main className="page">
        <div className="run-head">
          <RunStatusBadge status={data.status} />
          <h1 className="run-head__test mono">{data.testKey}</h1>
        </div>

        <div className="digest">
          <div className="digest__item">
            <span className="eyebrow">When</span>
            <span className="digest__value">{new Date(data.createdAt).toLocaleString()}</span>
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
        </div>

        <div className="page__head storyboard__head">
          <h2 className="eyebrow">Storyboard</h2>
          <span className="count">
            {data.steps.length} of {data.stepCount} steps attempted
          </span>
        </div>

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
      </main>
    </>
  );
}
