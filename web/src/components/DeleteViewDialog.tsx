import { useDeleteView } from "../api/hooks";
import type { View } from "../api/types";
import { Dialog, DialogActions } from "./Dialog";

/**
 * Deleting a view is permanent and takes its elements with it, so it gets a confirm
 * step — unlike ignoring an element, which is reversible and doesn't.
 */
export function DeleteViewDialog({
  view,
  onClose,
  onDeleted,
}: {
  /** The view to delete, or null when the dialog is closed. */
  view: View | null;
  onClose: () => void;
  onDeleted?: () => void;
}) {
  return (
    <Dialog open={view !== null} onClose={onClose}>
      {view && <DeleteViewForm view={view} onClose={onClose} onDeleted={onDeleted} />}
    </Dialog>
  );
}

function DeleteViewForm({
  view,
  onClose,
  onDeleted,
}: {
  view: View;
  onClose: () => void;
  onDeleted?: () => void;
}) {
  const remove = useDeleteView(view.appVersionId);

  function submit(event: React.FormEvent) {
    event.preventDefault();
    remove.mutate(view.id, {
      onSuccess: () => {
        onClose();
        onDeleted?.();
      },
    });
  }

  return (
    <form onSubmit={submit}>
      <h2 className="eyebrow">Delete view</h2>

      <p className="hint dialog__prose">
        <span className="mono">{view.slug || "this unnamed view"}</span> and its{" "}
        {view.elementCount ?? 0} element{view.elementCount === 1 ? "" : "s"} will be removed.
        This can't be undone — naming and locator health go with them.
      </p>

      {/* The practical reason someone deletes rather than leaves it: a screen is
          recognised by fingerprint, so while the view exists, re-capturing that screen
          lands back on it instead of starting fresh. */}
      <p className="hint dialog__prose">
        Capturing this screen again afterwards will create a new view.
      </p>

      {remove.isError && (
        <p className="status status--error dialog__error">{(remove.error as Error).message}</p>
      )}

      <DialogActions
        onCancel={onClose}
        confirmLabel="Delete"
        pending={remove.isPending}
        disabled={false}
        danger
      />
    </form>
  );
}
