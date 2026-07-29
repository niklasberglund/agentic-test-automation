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
 * One panel of the run storyboard.
 *
 * A passing step draws the **repository's** screenshot of the view it acted on, with the
 * target element boxed — replayed from curated data, so a green run costs no artifacts.
 *
 * The failing step draws what the device **actually showed**, captured at the moment it
 * failed. That swap is the point of the frame: a step fails precisely when the app was not
 * where the plan thought, so the repository's picture of the expected screen is exactly the
 * wrong thing to show — it depicts a screen that wasn't there. The bounding box is dropped
 * with it, since those coordinates describe the expected screen, not this one.
 *
 * A CALL_TOOL step has no screen at all — it acted outside the app — so it draws its ref and
 * arguments instead of an image. A failing one still shows the device shot: "the mower didn't
 * dock" and "the app never reflected that it docked" are different bugs, and the screen is what
 * separates them.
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

  // Captured only for the step that failed, and only when the device could still be read.
  const captured = step.failureScreenshotBlob;
  const toolArgs = Object.entries(step.toolArgs ?? {});

  return (
    <figure className={`frame frame--${state}`}>
      <figcaption className="frame__head">
        <span className="frame__step mono">{step.stepId}</span>
        <span className="frame__action mono">{step.action}</span>
        <span className={`dot dot--${state}`} aria-hidden="true" />
      </figcaption>

      <div className="frame__shot">
        {captured ? (
          <img src={blobUrl(captured)} alt="the screen when this step failed" loading="lazy" />
        ) : step.toolRef ? (
          // Stands in for the screenshot slot so the strip keeps one rhythm: every frame is
          // the same size and you read down the row without the tool steps jumping.
          <div className="frame__tool">
            <span className="frame__tool-ref mono">{step.toolRef}</span>
            {toolArgs.length > 0 && (
              <dl className="frame__tool-args mono">
                {toolArgs.map(([name, value]) => (
                  <div key={name}>
                    <dt>{name}</dt>
                    <dd>{value}</dd>
                  </div>
                ))}
              </dl>
            )}
          </div>
        ) : view?.screenshotBlob ? (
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
        {step.toolOutput && <p className="frame__tool-out mono">{step.toolOutput}</p>}
        {captured && <p className="frame__note">actual screen at failure</p>}
        {step.failurePageSourceBlob && (
          <a className="frame__source mono" href={blobUrl(step.failurePageSourceBlob)} target="_blank" rel="noreferrer">
            page source
          </a>
        )}
      </div>
    </figure>
  );
}
