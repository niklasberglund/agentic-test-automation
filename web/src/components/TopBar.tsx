import { Link, NavLink } from "react-router-dom";
import { useAppVersionSelection } from "./VersionPicker";

/**
 * The persistent top navigation.
 *
 * Five entries, and deliberately still five: Dashboard answers "is it OK right now",
 * Launches holds each execution, Test cases holds each test over time, Analytics
 * answers "why", and Repository is the ground truth all of it is planned against.
 * Anything narrower than one of those (the tool catalog, for instance) lives in a
 * `.subnav` inside its section rather than widening this bar — a nav that grows an
 * entry per feature stops being an information architecture.
 */
const SECTIONS: Array<{ to: string; label: string }> = [
  { to: "/dashboard", label: "Dashboard" },
  { to: "/launches", label: "Launches" },
  { to: "/tests", label: "Test cases" },
  { to: "/analytics", label: "Analytics" },
  { to: "/repository", label: "Repository" },
];

export function TopBar() {
  // Read-only here: the pickers live on the pages that can act on a version. This is
  // the readout of *what this report is of*, which every page needs and no page owns.
  const { apps, versions, appId, versionId } = useAppVersionSelection();
  const app = apps.data?.find((candidate) => candidate.id === appId);
  const version = versions.data?.find((candidate) => candidate.id === versionId);

  return (
    <header className="topbar">
      <Link to="/dashboard" className="topbar__brand">
        <i aria-hidden="true" />
        agentic<b>/reports</b>
      </Link>

      <nav className="topbar__nav">
        {SECTIONS.map((section) => (
          <NavLink
            key={section.to}
            to={section.to}
            className={({ isActive }) => `topbar__link${isActive ? " topbar__link--on" : ""}`}
          >
            {section.label}
          </NavLink>
        ))}
      </nav>

      <span className="topbar__env">
        {app ? `${app.name} · ${version?.label ?? "no version"}` : "no app selected"}
      </span>
    </header>
  );
}
