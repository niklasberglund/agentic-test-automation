import { useEffect, useRef, type ReactNode } from "react";

/**
 * Native <dialog> shell — the focus trap, the backdrop and Esc-to-close come with it.
 *
 * The body is mounted only while open, so a dialog's fields (and any failed mutation)
 * start clean every time it is reopened rather than showing the last attempt.
 */
export function Dialog({
  open,
  onClose,
  children,
}: {
  open: boolean;
  onClose: () => void;
  children: ReactNode;
}) {
  const ref = useRef<HTMLDialogElement>(null);

  useEffect(() => {
    const dialog = ref.current;
    if (!dialog) return;
    if (open && !dialog.open) dialog.showModal();
    if (!open && dialog.open) dialog.close();
  }, [open]);

  return (
    <dialog ref={ref} className="dialog" onClose={onClose}>
      {open && <div className="dialog__body">{children}</div>}
    </dialog>
  );
}

/** Cancel / confirm pair, so every dialog puts them in the same place. */
export function DialogActions({
  onCancel,
  confirmLabel,
  pending,
  disabled,
}: {
  onCancel: () => void;
  confirmLabel: string;
  pending: boolean;
  disabled: boolean;
}) {
  return (
    <div className="dialog__actions">
      <button type="button" className="btn" onClick={onCancel}>
        Cancel
      </button>
      <button type="submit" className="btn btn--primary" disabled={disabled || pending}>
        {pending ? "Working…" : confirmLabel}
      </button>
    </div>
  );
}
