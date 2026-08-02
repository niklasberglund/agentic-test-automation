import { NavLink, useSearchParams } from "react-router-dom";

/**
 * Views and tools are two faces of the same thing — what a plan can be grounded onto — so
 * they share a section rather than each taking a slot in the top nav. Keeping the top nav
 * at five entries is what makes it readable as an information architecture rather than a
 * list of features.
 *
 * The app/version selection lives in the query string, so it has to be carried across:
 * losing it here would silently swap which version's tools you are looking at.
 */
const TABS = [
  { to: "/repository", label: "views", end: true },
  { to: "/repository/tools", label: "tools", end: false },
];

export function RepositorySubnav() {
  const [params] = useSearchParams();
  const query = params.toString();

  return (
    <nav className="subnav">
      {TABS.map((tab) => (
        <NavLink
          key={tab.to}
          to={query ? `${tab.to}?${query}` : tab.to}
          end={tab.end}
          className={({ isActive }) => `subnav__link${isActive ? " subnav__link--on" : ""}`}
        >
          {tab.label}
        </NavLink>
      ))}
    </nav>
  );
}
