import { Link, NavLink } from "react-router-dom";
import { useAppVersionSelection } from "./VersionPicker";

/**
 * The persistent top navigation.
 *
 * Five entries, and deliberately still five: Dashboard answers "is it OK right now",
 * Test runs holds each execution, Test cases holds each test over time, Analytics
 * answers "why", and Repository is the ground truth all of it is planned against.
 * Anything narrower than one of those (the tool catalog, for instance) lives in a
 * `.subnav` inside its section rather than widening this bar — a nav that grows an
 * entry per feature stops being an information architecture.
 */
const SECTIONS: Array<{ to: string; label: string }> = [
  { to: "/dashboard", label: "Dashboard" },
  { to: "/launches", label: "Test runs" },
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
      {/*
        Settings is not a sixth section. Everything in the nav above reports on what happened;
        this changes what the backend will do next, and giving it equal billing would make the
        five read as a list of features rather than an architecture. A control on the right, past
        the environment readout, is where a thing you visit twice a year belongs.
      */}
      <NavLink
        to="/settings"
        className={({ isActive }) => `topbar__gear${isActive ? " topbar__gear--on" : ""}`}
        aria-label="Settings"
        title="Settings"
      >
        <GearIcon />
      </NavLink>
    </header>
  );
}

/** Inline rather than an icon font: one glyph does not justify a dependency or a request. */
function GearIcon() {
  return (
    <svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" strokeWidth="1.6" aria-hidden="true">
      <circle cx="12" cy="12" r="3" />
      <path d="M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 0 1-4 0v-.09a1.65 1.65 0 0 0-1.08-1.51 1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 0 1 0-4h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06a1.65 1.65 0 0 0 1.82.33H9a1.65 1.65 0 0 0 1-1.51V3a2 2 0 0 1 4 0v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82V9a1.65 1.65 0 0 0 1.51 1H21a2 2 0 0 1 0 4h-.09a1.65 1.65 0 0 0-1.51 1z" />
    </svg>
  );
}
