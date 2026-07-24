import { useEffect, useRef, useState } from "react";

interface Props {
  value: string;
  placeholder: string;
  ariaLabel: string;
  onSave: (next: string) => Promise<unknown>;
}

type State = { kind: "idle" } | { kind: "saving" } | { kind: "saved" } | { kind: "error"; message: string };

/**
 * Commits on blur or Enter, reverts on Escape. Crawler snapshots arrive unnamed,
 * so naming is the highest-traffic action in the app — it should cost one click,
 * not a modal.
 */
export function InlineEdit({ value, placeholder, ariaLabel, onSave }: Props) {
  const [draft, setDraft] = useState(value);
  const [state, setState] = useState<State>({ kind: "idle" });
  const committed = useRef(value);

  // Adopt server values when they change underneath us (e.g. after a refetch).
  useEffect(() => {
    committed.current = value;
    setDraft(value);
  }, [value]);

  async function commit() {
    const next = draft.trim();
    if (next === committed.current) return;

    setState({ kind: "saving" });
    try {
      await onSave(next);
      committed.current = next;
      setState({ kind: "saved" });
      setTimeout(() => setState({ kind: "idle" }), 1400);
    } catch (error) {
      setDraft(committed.current);
      setState({ kind: "error", message: error instanceof Error ? error.message : "Save failed" });
    }
  }

  return (
    <div className="inline">
      <input
        className={`inline__input${draft ? "" : " inline__input--empty"}`}
        aria-label={ariaLabel}
        value={draft}
        placeholder={placeholder}
        onChange={(event) => setDraft(event.target.value)}
        onBlur={() => void commit()}
        onKeyDown={(event) => {
          if (event.key === "Enter") event.currentTarget.blur();
          if (event.key === "Escape") {
            setDraft(committed.current);
            event.currentTarget.blur();
          }
        }}
      />
      {state.kind === "saving" && <span className="inline__state">saving</span>}
      {state.kind === "saved" && <span className="inline__state">saved</span>}
      {state.kind === "error" && (
        <span className="inline__state inline__state--error" role="alert">
          {state.message}
        </span>
      )}
    </div>
  );
}
