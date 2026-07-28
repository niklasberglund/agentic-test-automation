import { useState, type FormEvent } from "react";
import { useCreateVersion } from "../api/hooks";
import type { AppVersion } from "../api/types";
import { Dialog, DialogActions } from "./Dialog";

/**
 * Captures land in an app *version*, so one has to exist before a device session is
 * worth opening. The crawler creates versions implicitly from `--app-version`; the UI
 * needs to say it out loud.
 */
export function NewVersionDialog({
  open,
  appId,
  onClose,
  onCreated,
}: {
  open: boolean;
  appId: string | undefined;
  onClose: () => void;
  onCreated: (version: AppVersion) => void;
}) {
  return (
    <Dialog open={open} onClose={onClose}>
      <NewVersionForm appId={appId} onClose={onClose} onCreated={onCreated} />
    </Dialog>
  );
}

function NewVersionForm({
  appId,
  onClose,
  onCreated,
}: {
  appId: string | undefined;
  onClose: () => void;
  onCreated: (version: AppVersion) => void;
}) {
  const [label, setLabel] = useState("");
  const create = useCreateVersion(appId);

  function submit(event: FormEvent) {
    event.preventDefault();
    const trimmed = label.trim();
    if (!trimmed || !appId) return;
    create.mutate(
      { label: trimmed },
      {
        onSuccess: (version) => {
          onCreated(version);
          onClose();
        },
      },
    );
  }

  return (
    <form onSubmit={submit}>
      <h2 className="eyebrow">New version</h2>

      <label className="field">
        <span className="eyebrow field__label">Label</span>
        <input
          className="inline__input"
          value={label}
          autoFocus
          placeholder="e.g. 1.4.0 or main-nightly"
          onChange={(event) => setLabel(event.target.value)}
        />
      </label>

      {create.isError && (
        <p className="status status--error dialog__error">{(create.error as Error).message}</p>
      )}

      <DialogActions
        onCancel={onClose}
        confirmLabel="Create"
        pending={create.isPending}
        disabled={!label.trim() || !appId}
      />
    </form>
  );
}
