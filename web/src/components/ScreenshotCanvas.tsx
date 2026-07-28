import { useState } from "react";
import { blobUrl } from "../api/client";
import type { Element } from "../api/types";

interface Props {
  screenshotBlob: string | null | undefined;
  elements: Element[];
  /**
   * Ignored elements get a box too, but only while one is under inspection — drawing
   * them permanently would undo the decluttering that ignoring them was for.
   */
  ignoredElements?: Element[];
  activeId: string | null;
  onActiveChange: (id: string | null) => void;
}

/**
 * The screenshot with its elements drawn back on top of it. Bounding boxes are
 * captured in device pixels, so they are positioned as percentages of the
 * image's natural size — that keeps them correct at any rendered width without
 * measuring the DOM.
 */
export function ScreenshotCanvas({
  screenshotBlob,
  elements,
  ignoredElements = [],
  activeId,
  onActiveChange,
}: Props) {
  const [natural, setNatural] = useState<{ width: number; height: number } | null>(null);

  if (!screenshotBlob) {
    return (
      <div className="canvas canvas--empty">
        <p className="hint">
          No screenshot for this view. Capture one with <span className="mono">crawl snapshot</span>.
        </p>
      </div>
    );
  }

  // Loose != null on purpose: encodeDefaults=false means a box-less element arrives
  // with the field absent (undefined), not null, and the non-null assertion below
  // would then dereference it.
  const hasBox = (element: Element) => element.boundingBox != null;

  const boxed: Array<{ element: Element; ignored: boolean }> = [
    ...elements.filter(hasBox).map((element) => ({ element, ignored: false })),
    // Only the hovered one, so ignored elements stay off the canvas otherwise.
    ...ignoredElements
      .filter((element) => hasBox(element) && element.id === activeId)
      .map((element) => ({ element, ignored: true })),
  ];

  return (
    <div className="canvas">
      <img
        src={blobUrl(screenshotBlob)}
        alt="Screen capture with element bounds overlaid"
        onLoad={(event) =>
          setNatural({
            width: event.currentTarget.naturalWidth,
            height: event.currentTarget.naturalHeight,
          })
        }
      />

      {natural &&
        boxed.map(({ element, ignored }) => {
          const box = element.boundingBox!;
          return (
            <button
              key={element.id}
              type="button"
              className={
                `box${activeId === element.id ? " box--active" : ""}` +
                (ignored ? " box--ignored" : "")
              }
              style={{
                left: `${(box.x / natural.width) * 100}%`,
                top: `${(box.y / natural.height) * 100}%`,
                width: `${(box.width / natural.width) * 100}%`,
                height: `${(box.height / natural.height) * 100}%`,
              }}
              aria-label={
                `${element.slug}${ignored ? " (ignored)" : ""}, ` +
                `${box.width} by ${box.height} pixels at ${box.x}, ${box.y}`
              }
              onMouseEnter={() => onActiveChange(element.id)}
              onMouseLeave={() => onActiveChange(null)}
              onFocus={() => onActiveChange(element.id)}
              onBlur={() => onActiveChange(null)}
            >
              <span className="box__readout">
                {element.slug} · {box.x},{box.y} {box.width}×{box.height}
              </span>
            </button>
          );
        })}
    </div>
  );
}
