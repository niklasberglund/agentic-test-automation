import { useState } from "react";
import { blobUrl } from "../api/client";
import { useElements } from "../api/hooks";
import type { RunStep, View } from "../api/types";

interface Props {
  step: RunStep;
  /** The view the step's `view.element` ref names, if the repository still has it. */
  view: View | undefined;
  /** Steps after a failure were never attempted — drawn muted rather than as passes. */
  attempted: boolean;
}

/**
 * One panel of the run storyboard: the captured screenshot of the view a step acted on,
 * with that step's target element boxed.
 *
 * Nothing here is captured at run time. The screenshot and the bounding box come from
 * the curated repository, replayed in plan order — which is what makes a run legible
 * without the executor having to ship artifacts back for every step.
 */
export function StepFrame({ step, view, attempted }: Props) {
  const [natural, setNatural] = useState<{ width: number; height: number } | null>(null);
  // Ignored elements included: a step can legitimately target one that was ignored
  // after the plan was made, and a blank frame would read as a bug rather than as
  // the repository having moved on.
  const elements = useElements(view?.id, true);

  const elementSlug = step.targetElementRef?.split(".").slice(1).join(".");
  const element = elements.data?.find((candidate) => candidate.slug === elementSlug);
  const box = element?.boundingBox;

  const state = !attempted ? "skipped" : step.passed ? "ok" : "bad";

  return (
    <figure className={`frame frame--${state}`}>
      <figcaption className="frame__head">
        <span className="frame__step mono">{step.stepId}</span>
        <span className="frame__action mono">{step.action}</span>
        <span className={`dot dot--${state}`} aria-hidden="true" />
      </figcaption>

      <div className="frame__shot">
        {view?.screenshotBlob ? (
          <>
            <img
              src={blobUrl(view.screenshotBlob)}
              alt={`${view.slug} screen`}
              loading="lazy"
              onLoad={(event) =>
                setNatural({
                  width: event.currentTarget.naturalWidth,
                  height: event.currentTarget.naturalHeight,
                })
              }
            />
            {natural && box && (
              <span
                className="frame__box"
                style={{
                  left: `${(box.x / natural.width) * 100}%`,
                  top: `${(box.y / natural.height) * 100}%`,
                  width: `${(box.width / natural.width) * 100}%`,
                  height: `${(box.height / natural.height) * 100}%`,
                }}
              />
            )}
          </>
        ) : (
          <span className="frame__missing mono">
            {step.targetElementRef ? "view not in repository" : "no target"}
          </span>
        )}
      </div>

      <div className="frame__body">
        <p className="frame__desc">{step.description}</p>
        {step.targetElementRef && <p className="frame__ref mono">{step.targetElementRef}</p>}
        {step.inputData && <p className="frame__input mono">“{step.inputData}”</p>}
        {step.message && <p className="frame__msg mono">{step.message}</p>}
      </div>
    </figure>
  );
}
