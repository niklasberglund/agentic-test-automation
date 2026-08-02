/**
 * Sits inside the button that is waiting, so the thing you clicked is the thing that
 * shows progress. `aria-hidden` because the button's own label already changes to say
 * what is happening — a screen reader would otherwise announce an unlabelled graphic.
 */
export function Spinner() {
  return <span className="spinner" aria-hidden="true" />;
}
