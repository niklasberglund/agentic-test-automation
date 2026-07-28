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
  /** Clicking a box asks the side panel to scroll that element's row into view. */
  onReveal: (id: string) => void;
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
  onReveal,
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

  /**
   * Largest first, so the smallest box ends up on top and its stacking order is
   * stable regardless of what is hovered.
   *
   * A nested element sits geometrically inside its parent, and you can only reach it
   * by moving the pointer through the parent first. If hovering raised the parent
   * instead, the parent would cover the child and the child could never be pointed
   * at — so a child is always painted above its ancestors, and nothing re-orders on
   * hover.
   *
   * A child exactly filling its parent ties on area; Array.sort is stable, so
   * document order breaks the tie and the child (which comes second) still wins.
   */
  const area = (element: Element) => element.boundingBox!.width * element.boundingBox!.height;
  const ordered = [...boxed].sort((a, b) => area(b.element) - area(a.element));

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
        ordered.map(({ element, ignored }, index) => {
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
                zIndex: index + 1,
              }}
              aria-label={
                `${element.slug}${ignored ? " (ignored)" : ""}, ` +
                `${box.width} by ${box.height} pixels at ${box.x}, ${box.y}`
              }
              onClick={() => onReveal(element.id)}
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
