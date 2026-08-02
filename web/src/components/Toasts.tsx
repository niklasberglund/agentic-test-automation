import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from "react";
import type { TokenUsage } from "../api/types";

const DISMISS_AFTER_MS = 6000;

export interface Toast {
  id: number;
  message: string;
  detail?: string;
}

interface ToastApi {
  push: (toast: Omit<Toast, "id">) => void;
}

const ToastContext = createContext<ToastApi | null>(null);

/**
 * Transient, self-dismissing notices. Mounted once at the root so a toast raised from a
 * mutation outlives the component that fired it — a capture toast has to survive the
 * operator navigating to the view that was just captured.
 */
export function ToastProvider({ children }: { children: ReactNode }) {
  const [toasts, setToasts] = useState<Toast[]>([]);
  const nextId = useRef(0);
  const timers = useRef(new Set<ReturnType<typeof setTimeout>>());

  const dismiss = useCallback((id: number) => {
    setToasts((current) => current.filter((toast) => toast.id !== id));
  }, []);

  const push = useCallback(
    (toast: Omit<Toast, "id">) => {
      const id = nextId.current++;
      setToasts((current) => [...current, { ...toast, id }]);
      const timer = setTimeout(() => {
        timers.current.delete(timer);
        dismiss(id);
      }, DISMISS_AFTER_MS);
      timers.current.add(timer);
    },
    [dismiss],
  );

  // StrictMode mounts twice in dev; without this the first mount's timers fire against
  // an unmounted tree.
  useEffect(() => {
    const pending = timers.current;
    return () => {
      pending.forEach(clearTimeout);
      pending.clear();
    };
  }, []);

  const api = useMemo(() => ({ push }), [push]);

  return (
    <ToastContext.Provider value={api}>
      {children}
      {/* polite: a token count is worth reading, never worth interrupting. */}
      <div className="toasts" role="status" aria-live="polite">
        {toasts.map((toast) => (
          <button
            type="button"
            key={toast.id}
            className="toast"
            onClick={() => dismiss(toast.id)}
            title="dismiss"
          >
            <span className="toast__msg">{toast.message}</span>
            {toast.detail && <span className="toast__detail mono">{toast.detail}</span>}
          </button>
        ))}
      </div>
    </ToastContext.Provider>
  );
}

export function useToasts(): ToastApi {
  const api = useContext(ToastContext);
  if (!api) throw new Error("useToasts must be used inside a ToastProvider");
  return api;
}

/**
 * Every action that spends tokens reports them the same way. Callers hand over whatever
 * the API returned; a null usage means no model was reached, and raises nothing — a toast
 * for a free action would train the operator to ignore the ones that cost money.
 */
export function useTokenToast() {
  const { push } = useToasts();
  return useCallback(
    (action: string, usage: TokenUsage | null | undefined) => {
      if (!usage) return;
      push({ message: `${action} · ${formatTokens(total(usage))} tokens`, detail: breakdown(usage) });
    },
    [push],
  );
}

/** Cache reads and writes are billed too, so the headline number counts all four. */
function total(usage: TokenUsage): number {
  return (
    usage.inputTokens +
    usage.outputTokens +
    (usage.cacheReadTokens ?? 0) +
    (usage.cacheCreationTokens ?? 0)
  );
}

function breakdown(usage: TokenUsage): string {
  const parts = [`${formatTokens(usage.inputTokens)} in`, `${formatTokens(usage.outputTokens)} out`];
  const cached = (usage.cacheReadTokens ?? 0) + (usage.cacheCreationTokens ?? 0);
  if (cached > 0) parts.push(`${formatTokens(cached)} cached`);
  // Last, and only when the backend recorded it: a token count means something different on
  // each model, and which one ran is now a setting the operator may have changed this morning.
  if (usage.model) parts.push(usage.model);
  return parts.join(" · ");
}

function formatTokens(count: number): string {
  return count.toLocaleString();
}
