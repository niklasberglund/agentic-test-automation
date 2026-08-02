import type { ReactNode } from "react";

/**
 * A panel the backend cannot fill yet.
 *
 * This design is organised around a **launch** — one invocation of the suite — and around
 * durations, tags and token spend, none of which the test library reports today. The
 * alternative to this component was filling those panels with plausible numbers, which is
 * strictly worse than an empty one: a report that invents a figure teaches you to distrust
 * the figures that are real.
 *
 * So every such panel names the field it is waiting for and points at the spec. It is
 * styled as deliberately-empty (dashed, hatched, muted) rather than as an error or a
 * loading state, because it is neither: nothing failed and nothing is on its way.
 *
 * Each `needs` value here has a matching row in REPORTINGPLAN.md. When a field starts
 * arriving, its `<Pending>` is deleted — that is the whole migration.
 */
export function Pending({
  title,
  needs,
  children,
  inline = false,
}: {
  title: string;
  /** The wire fields this panel is waiting on, exactly as REPORTINGPLAN.md names them. */
  needs: string[];
  children?: ReactNode;
  inline?: boolean;
}) {
  return (
    <div className={`pending${inline ? " pending--inline" : ""}`}>
      <p className="pending__head">{title}</p>
      <p className="pending__body">
        {children}{" "}
        <span>
          Waiting on{" "}
          {needs.map((field, index) => (
            <span key={field}>
              {index > 0 && (index === needs.length - 1 ? " and " : ", ")}
              <span className="pending__field">{field}</span>
            </span>
          ))}
          .{" "}
          {/* Not a router link: the plan is a Markdown file in the repo, not a page of
              this app, and pretending otherwise would 404. */}
          <span className="pending__link">See REPORTINGPLAN.md</span>
        </span>
      </p>
    </div>
  );
}
