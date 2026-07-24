import type { ReactNode } from "react";
import { Link } from "react-router-dom";

/** The persistent top rail: identity on the left, context controls on the right. */
export function Rail({ children }: { children?: ReactNode }) {
  return (
    <header className="rail">
      <Link to="/views" className="rail__mark mono">
        element<span>/</span>repository
      </Link>
      <span className="rail__sep mono">·</span>
      {children}
    </header>
  );
}
