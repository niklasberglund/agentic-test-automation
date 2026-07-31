import { useEffect, useRef, useState } from "react";
import { blobUrl } from "../api/client";
import type { Element } from "../api/types";
import type { Reveal } from "./ElementList";
import { isTallCapture } from "./tallCapture";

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
  /**
   * The mirror of [onReveal], and only meaningful on a stitched capture: with a screenshot
   * fifteen screens tall, hovering a row for an element far down it lights up a box nobody
   * can see. Clicking the row scrolls the canvas to it.
   */
  reveal?: Reveal | null;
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
  reveal,
}: Props) {
  const [natural, setNatural] = useState<{ width: number; height: number } | null>(null);
  const boxes = useRef(new Map<string, HTMLButtonElement>());

  // Only ever scrolls the canvas's own overflow — `block: "nearest"` leaves the page
  // alone when the box is already in view, so a reveal of something visible does nothing.
  useEffect(() => {
    if (!reveal) return;
    const box = boxes.current.get(reveal.id);
    if (!box) return;
    const calm = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
    box.scrollIntoView({ behavior: calm ? "auto" : "smooth", block: "nearest" });
  }, [reveal]);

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

  // Laid out at full height a stitched capture would push everything else off the page.
  const tall = isTallCapture(natural);

  return (
    <div className={`canvas${tall ? " canvas--tall" : ""}`}>
      {/* The boxes' positioning context, and it has to be this element rather than
          `.canvas`: a percentage `top` resolves against the containing block's height, and
          once `.canvas` gained a max-height to scroll a stitched capture, that height was
          the visible window rather than the picture. Every box collapsed into the top of
          the frame. This wrapper is the image's full height, scrolled or not. */}
      <div className="canvas__stage">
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
                ref={(node) => {
                  if (node) boxes.current.set(element.id, node);
                  else boxes.current.delete(element.id);
                }}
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
    </div>
  );
}
