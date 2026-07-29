import type { ReactNode } from "react";

/**
 * The per-page context bar above the content column. Navigation and identity moved to
 * the left sidebar; what stays here is whatever the *current* page needs at hand —
 * the app/version pickers, a back link, page-scoped actions.
 */
export function Rail({ children }: { children?: ReactNode }) {
  return <header className="rail">{children}</header>;
}
