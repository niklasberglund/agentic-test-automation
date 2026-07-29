import { Link, NavLink } from "react-router-dom";

/**
 * The persistent left navigation: identity on top, one entry per top-level section.
 *
 * Sections live in this array rather than as hand-written markup so adding a page is a
 * one-line change. `end` is only for routes that are a prefix of their own children —
 * `/views` would otherwise stay lit while you are on `/views/:id`, except that we *want*
 * it lit there: a detail page belongs to its section. So no route sets `end`, and the
 * field exists for a future section that needs the opposite.
 */
const SECTIONS: Array<{ to: string; label: string; end?: boolean }> = [
  { to: "/views", label: "views" },
  { to: "/tools", label: "tools" },
  { to: "/runs", label: "runs" },
];

export function Sidebar() {
  return (
    <aside className="side">
      <Link to="/views" className="side__mark mono">
        element<span>/</span>repository
      </Link>

      <nav className="side__nav">
        {SECTIONS.map((section) => (
          <NavLink
            key={section.to}
            to={section.to}
            end={section.end}
            className={({ isActive }) => `side__link mono${isActive ? " side__link--on" : ""}`}
          >
            {section.label}
          </NavLink>
        ))}
      </nav>
    </aside>
  );
}
