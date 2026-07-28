import { useState, type FormEvent } from "react";
import { useCreateApp } from "../api/hooks";
import type { App } from "../api/types";
import { Dialog, DialogActions } from "./Dialog";

/** The platforms the crawler can drive; the backend stores the string as-is. */
const PLATFORMS = ["android", "ios"];

export function NewAppDialog({
  open,
  onClose,
  onCreated,
}: {
  open: boolean;
  onClose: () => void;
  onCreated: (app: App) => void;
}) {
  return (
    <Dialog open={open} onClose={onClose}>
      <NewAppForm onClose={onClose} onCreated={onCreated} />
    </Dialog>
  );
}

function NewAppForm({ onClose, onCreated }: { onClose: () => void; onCreated: (app: App) => void }) {
  const [name, setName] = useState("");
  const [platform, setPlatform] = useState(PLATFORMS[0]);
  const create = useCreateApp();

  function submit(event: FormEvent) {
    event.preventDefault();
    const trimmed = name.trim();
    if (!trimmed) return;
    create.mutate(
      { name: trimmed, platform },
      {
        onSuccess: (app) => {
          onCreated(app);
          onClose();
        },
      },
    );
  }

  return (
    <form onSubmit={submit}>
      <h2 className="eyebrow">New app</h2>

      <label className="field">
        <span className="eyebrow field__label">Name</span>
        <input
          className="inline__input"
          value={name}
          autoFocus
          placeholder="e.g. Checkout"
          onChange={(event) => setName(event.target.value)}
        />
      </label>

      <label className="field">
        <span className="eyebrow field__label">Platform</span>
        <select
          className="picker picker--block"
          value={platform}
          onChange={(event) => setPlatform(event.target.value)}
        >
          {PLATFORMS.map((value) => (
            <option key={value} value={value}>
              {value}
            </option>
          ))}
        </select>
      </label>

      {create.isError && (
        <p className="status status--error dialog__error">{(create.error as Error).message}</p>
      )}

      <DialogActions
        onCancel={onClose}
        confirmLabel="Create"
        pending={create.isPending}
        disabled={!name.trim()}
      />
    </form>
  );
}
