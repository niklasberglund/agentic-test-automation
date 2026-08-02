import { useTools } from "../api/tools";
import type { ToolCatalogEntry } from "../api/types";
import { RepositorySubnav } from "../components/RepositorySubnav";
import { useAppVersionSelection, VersionPicker } from "../components/VersionPicker";

/** A tool nobody has re-registered in a fortnight is probably gone from the suite. */
const STALE_AFTER_MS = 14 * 24 * 60 * 60 * 1000;

function seenAgo(at: number): string {
  const days = Math.floor((Date.now() - at) / 86_400_000);
  if (days <= 0) return "today";
  if (days === 1) return "yesterday";
  return `${days} days ago`;
}

/**
 * The domain-tool catalog: what the test suite offers the planner beyond the app's own UI.
 *
 * Read-only on purpose. Tools are classes on the suite's classpath, and the backend only hears
 * about one when the suite runs and sends its manifest with a plan resolve. That makes this page
 * a mirror of code — which is exactly why it is trustworthy, and why there is no "+ tool" button.
 */
export function ToolsPage() {
  const selection = useAppVersionSelection();
  const { versionId } = selection;
  const tools = useTools(versionId);

  return (
    <main className="page">
      <div className="page__head">
        <h1>Repository</h1>
        <VersionPicker selection={selection} />
        <RepositorySubnav />
      </div>

      <div className="page__head page__head--tight">
        <h2 className="eyebrow">Domain tools</h2>
        <span className="count">{tools.data?.length ?? 0}</span>
        <span className="meta">what a plan can call besides the app's own UI</span>
      </div>

      {tools.isLoading && <p className="status">Loading tools…</p>}
      {tools.isError && (
        <p className="status status--error">Couldn't load tools for this version.</p>
      )}

      {tools.data?.length === 0 && (
        <p className="hint">
          No tools registered for this version. A tool is a class in your test suite
          implementing <span className="mono">AgenticTool</span>, listed in{" "}
          <span className="mono">META-INF/services/com.agentictest.test.tools.AgenticTool</span>.
          It appears here the first time the suite runs and resolves a plan.
        </p>
      )}

      <ul className="tools">
        {(tools.data ?? []).map((tool) => (
          <ToolCard key={tool.ref} tool={tool} />
        ))}
      </ul>
    </main>
  );
}

function ToolCard({ tool }: { tool: ToolCatalogEntry }) {
  const params = tool.parameters ?? [];
  const callers = tool.usedByTests ?? [];
  const stale = Date.now() - tool.lastSeenAt > STALE_AFTER_MS;

  return (
    <li className={`tool${stale ? " tool--stale" : ""}`}>
      <div className="tool__head">
        <span className="tool__ref mono">{tool.ref}</span>
        <span className="tool__seen count" title={new Date(tool.lastSeenAt).toLocaleString()}>
          seen {seenAgo(tool.lastSeenAt)}
        </span>
      </div>

      <p className="tool__desc">{tool.description}</p>

      {params.length > 0 && (
        <dl className="tool__params">
          {params.map((param) => (
            <div className="tool__param" key={param.name}>
              <dt className="mono">
                {param.name}
                {param.required === false && <span className="tool__optional"> optional</span>}
              </dt>
              <dd>
                {param.description}
                {param.example && <span className="tool__example mono"> e.g. “{param.example}”</span>}
              </dd>
            </div>
          ))}
        </dl>
      )}

      <p className="tool__callers">
        {callers.length === 0 ? (
          // Registered but unused is a normal, and interesting, state: the tool exists and no
          // plan has been grounded onto it, which usually means no Markdown asks for it yet.
          <span className="tool__none">no plan calls this yet</span>
        ) : (
          <>
            <span className="eyebrow">Called by</span>{" "}
            {callers.map((testKey) => (
              <span className="tool__caller mono" key={testKey}>
                {testKey}
              </span>
            ))}
          </>
        )}
      </p>

      {stale && (
        <p className="tool__warn">
          Not registered by a recent run. If it was deleted from the suite, plans that call it
          will fail on their next run — and re-plan, since a missing tool counts as drift.
        </p>
      )}
    </li>
  );
}
