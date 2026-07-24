import { Link, useSearchParams } from "react-router-dom";
import { blobUrl } from "../api/client";
import { useApps, useVersions, useViews } from "../api/hooks";
import { Rail } from "../components/Rail";

export function ViewsPage() {
  const [params, setParams] = useSearchParams();
  const apps = useApps();
  const appId = params.get("app") ?? apps.data?.[0]?.id;

  const versions = useVersions(appId);
  const versionId = params.get("version") ?? versions.data?.[0]?.id;

  const views = useViews(versionId);

  function select(key: "app" | "version", value: string) {
    const next = new URLSearchParams(params);
    next.set(key, value);
    // Picking a different app invalidates the chosen version.
    if (key === "app") next.delete("version");
    setParams(next, { replace: true });
  }

  return (
    <>
      <Rail>
        <select
          className="picker"
          aria-label="App"
          value={appId ?? ""}
          disabled={!apps.data || apps.data.length === 0}
          onChange={(event) => select("app", event.target.value)}
        >
          {(apps.data ?? []).map((app) => (
            <option key={app.id} value={app.id}>
              {app.name}
            </option>
          ))}
          {apps.data?.length === 0 && <option value="">no apps</option>}
        </select>

        <select
          className="picker"
          aria-label="App version"
          value={versionId ?? ""}
          disabled={!versions.data || versions.data.length === 0}
          onChange={(event) => select("version", event.target.value)}
        >
          {(versions.data ?? []).map((version) => (
            <option key={version.id} value={version.id}>
              {version.label}
            </option>
          ))}
          {versions.data?.length === 0 && <option value="">no versions</option>}
        </select>
      </Rail>

      <main className="page">
        {apps.isError && <p className="status status--error">Can't reach the backend on /api. Is it running?</p>}

        {apps.data?.length === 0 && (
          <p className="hint">
            No apps yet. Create one with <span className="mono">POST /api/apps</span>, then capture a screen
            with <span className="mono">crawl snapshot</span>.
          </p>
        )}

        {versionId && (
          <>
            <div className="page__head">
              <h1 className="eyebrow">Views</h1>
              <span className="count">{views.data?.length ?? 0}</span>
            </div>

            {views.isLoading && <p className="status">Loading views…</p>}
            {views.isError && <p className="status status--error">Couldn't load views for this version.</p>}

            {views.data?.length === 0 && (
              <p className="hint">
                No views captured for this version. Run <span className="mono">crawl snapshot</span> against a
                running app to add one.
              </p>
            )}

            <div className="grid">
              {(views.data ?? []).map((view, index) => (
                <Link
                  key={view.id}
                  to={`/views/${view.id}`}
                  className="card"
                  style={{ animationDelay: `${Math.min(index, 12) * 25}ms` }}
                >
                  <div className="card__frame">
                    {view.screenshotBlob ? (
                      <img src={blobUrl(view.screenshotBlob)} alt="" loading="lazy" />
                    ) : (
                      <span className="card__frame--empty">no capture</span>
                    )}
                  </div>
                  <div className="card__meta">
                    <span className="card__slug">{view.slug}</span>
                    <span className="count">{view.elementCount ?? 0}</span>
                  </div>
                </Link>
              ))}
            </div>
          </>
        )}
      </main>
    </>
  );
}
