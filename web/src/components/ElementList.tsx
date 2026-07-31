import { useEffect, useRef, useState } from "react";
import { InlineEdit } from "./InlineEdit";
import type { Element, LocatorStrategy } from "../api/types";

/**
 * A request to reveal one element's row. The nonce is what makes clicking the same
 * box twice reveal it twice — the id alone wouldn't change, so the effect below
 * would never re-run.
 */
export interface Reveal {
  id: string;
  nonce: number;
}

/** Kept in step with the `element-flash` keyframes in styles.css. */
const FLASH_MS = 2800;

interface Props {
  elements: Element[];
  activeId: string | null;
  onActiveChange: (id: string | null) => void;
  /** Ignored by lists that don't contain the requested id, so both can take it. */
  reveal?: Reveal | null;
  /**
   * Clicking a row asks the canvas to bring that element's box into view. It matters on a
   * stitched scrolling capture, where the box may be ten screens down the screenshot and
   * lighting it up on hover shows the operator nothing.
   */
  onReveal?: (id: string) => void;
  onRename: (id: string, slug: string) => Promise<unknown>;
  onDescribe: (id: string, description: string) => Promise<unknown>;
  /** Renders the ignored variant: dimmed rows whose control restores instead of ignores. */
  ignored?: boolean;
  onSetIgnored: (id: string, ignored: boolean) => Promise<unknown>;
}

const STRATEGY_LABEL: Record<LocatorStrategy, string> = {
  ACCESSIBILITY_ID: "accessibility-id",
  RESOURCE_ID: "resource-id",
  UIAUTOMATOR: "uiautomator",
  XPATH: "xpath",
  CLASS_NAME: "class-name",
};

export function ElementList({
  elements,
  activeId,
  onActiveChange,
  reveal,
  onReveal,
  onRename,
  onDescribe,
  ignored = false,
  onSetIgnored,
}: Props) {
  const rows = useRef(new Map<string, HTMLDivElement>());

  /**
   * The flash is driven straight on the DOM node rather than through a className,
   * because a repeat reveal of the row that is already flashing has to restart the
   * animation — and re-rendering with a class that is already there wouldn't.
   * Removing it, forcing a reflow, and adding it back is what restarts it.
   */
  useEffect(() => {
    if (!reveal) return;
    const row = rows.current.get(reveal.id);
    if (!row) return; // The other list owns this element.

    const calm = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
    row.scrollIntoView({ behavior: calm ? "auto" : "smooth", block: "center" });
    row.classList.remove("element--flash");
    void row.offsetWidth;
    row.classList.add("element--flash");

    const timer = setTimeout(() => row.classList.remove("element--flash"), FLASH_MS);
    return () => clearTimeout(timer);
  }, [reveal]);

  if (elements.length === 0) {
    return <p className="hint">This view has no elements yet.</p>;
  }

  return (
    <div>
      {elements.map((element) => (
        <div
          key={element.id}
          ref={(node) => {
            if (node) rows.current.set(element.id, node);
            else rows.current.delete(element.id);
          }}
          className={
            `element${activeId === element.id ? " element--active" : ""}` +
            (ignored ? " element--ignored" : "")
          }
          // Ignored rows drive the highlight too: their box is drawn on the canvas
          // only while hovered, which is how you find out where one actually sits.
          onMouseEnter={() => onActiveChange(element.id)}
          onMouseLeave={() => onActiveChange(null)}
          // Clicks that land on a control belong to that control — renaming an element
          // must not be read as asking to go look at it.
          onClick={(event) => {
            if ((event.target as HTMLElement).closest("button, input, textarea, a")) return;
            onReveal?.(element.id);
          }}
        >
          <div className="element__head">
            <span className="element__kind">{element.kind}</span>
            <IgnoreToggle
              name={element.slug || element.id}
              ignored={ignored}
              onToggle={() => onSetIgnored(element.id, !ignored)}
            />
          </div>

          {/* Two identical-looking text fields side by side say nothing about which
              is the ref a plan targets and which is prose, so each is labelled. */}
          <div className="element__field">
            <span className="element__label">slug</span>
            <InlineEdit
              value={element.slug}
              placeholder="name this element"
              ariaLabel={`Element slug for ${element.slug || element.id}`}
              onSave={(slug) => onRename(element.id, slug)}
            />
          </div>

          <div className="element__field">
            <span className="element__label">description</span>
            <InlineEdit
              value={element.description}
              placeholder="what is it for?"
              ariaLabel={`Element description for ${element.slug || element.id}`}
              onSave={(description) => onDescribe(element.id, description)}
            />
          </div>

          {/* Same gutter as the fields above, so the whole row reads as one
              key/value table — and the strategy column gets a heading. */}
          {(element.locators ?? []).length > 0 && (
            <div className="element__field element__field--top">
              <span className="element__label">locators</span>
              <ul className="locators">
                {[...(element.locators ?? [])]
                  .sort((a, b) => a.priority - b.priority)
                  .map((locator) => {
                    const wins = locator.successCount ?? 0;
                    const attempts = wins + (locator.failureCount ?? 0);
                    return (
                      <li key={locator.id} className="locator">
                        <span className="locator__priority">{locator.priority}</span>
                        <span className="locator__strategy">{STRATEGY_LABEL[locator.strategy]}</span>
                        <span className="locator__value" title={locator.value}>
                          {locator.value}
                        </span>
                        {attempts > 0 && (
                          <span className="locator__health">
                            {wins}/{attempts}
                          </span>
                        )}
                      </li>
                    );
                  })}
              </ul>
            </div>
          )}
        </div>
      ))}
    </div>
  );
}

/**
 * Follows the InlineEdit contract: await the promise, no optimistic reordering. The
 * row moves between sections when the refetch lands, which reads as a real state
 * change rather than a flicker.
 *
 * Clicking this while a slug field is dirty blurs the input first, so InlineEdit's
 * commit fires and then this does — two partial PATCHes to different fields of the
 * same element, both of which land. Don't "fix" that with onMouseDown.
 */
function IgnoreToggle({
  name,
  ignored,
  onToggle,
}: {
  name: string;
  ignored: boolean;
  onToggle: () => Promise<unknown>;
}) {
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function click() {
    setPending(true);
    setError(null);
    try {
      await onToggle();
    } catch (e) {
      setError(e instanceof Error ? e.message : "Failed");
    } finally {
      setPending(false);
    }
  }

  const verb = ignored ? "restore" : "ignore";
  return (
    <>
      {error && (
        <span className="inline__state inline__state--error" role="alert">
          {error}
        </span>
      )}
      <button
        type="button"
        className="btn btn--quiet element__action"
        disabled={pending}
        aria-label={`${verb} ${name}`}
        onClick={click}
      >
        {pending ? `${verb.slice(0, -1)}ing…` : verb}
      </button>
    </>
  );
}
