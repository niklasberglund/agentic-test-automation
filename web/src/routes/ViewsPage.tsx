import { useState } from "react";
import { Link, useSearchParams } from "react-router-dom";
import { blobUrl } from "../api/client";
import { useApps, useVersions, useViews } from "../api/hooks";
import type { View } from "../api/types";
import { CapturePanel } from "../components/CapturePanel";
import { DeleteViewDialog } from "../components/DeleteViewDialog";
import { NewAppDialog } from "../components/NewAppDialog";
import { NewVersionDialog } from "../components/NewVersionDialog";
import { Rail } from "../components/Rail";

export function ViewsPage() {
  const [params, setParams] = useSearchParams();
  const [newAppOpen, setNewAppOpen] = useState(false);
  const [newVersionOpen, setNewVersionOpen] = useState(false);
  // Holding the view itself, not just its id, keeps the confirm text correct even as the
  // listing refetches underneath.
  const [pendingDelete, setPendingDelete] = useState<View | null>(null);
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

        <button type="button" className="btn btn--rail" onClick={() => setNewAppOpen(true)}>
          + app
        </button>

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

        <button
          type="button"
          className="btn btn--rail"
          disabled={!appId}
          onClick={() => setNewVersionOpen(true)}
        >
          + version
        </button>
      </Rail>

      <NewAppDialog
        open={newAppOpen}
        onClose={() => setNewAppOpen(false)}
        onCreated={(app) => select("app", app.id)}
      />

      <NewVersionDialog
        open={newVersionOpen}
        appId={appId}
        onClose={() => setNewVersionOpen(false)}
        onCreated={(version) => select("version", version.id)}
      />

      <main className="page">
        {apps.isError && <p className="status status--error">Can't reach the backend on /api. Is it running?</p>}

        {apps.data?.length === 0 && (
          <p className="hint">
            No apps yet. Add one with <span className="mono">+ app</span> above, then add a
            version to capture screens into.
          </p>
        )}

        {appId && versions.data?.length === 0 && (
          <p className="hint">
            This app has no versions yet. Add one with <span className="mono">+ version</span> above —
            captured screens belong to a version.
          </p>
        )}

        {versionId && (
          <>
            <CapturePanel versionId={versionId} />

            <div className="page__head">
              <h1 className="eyebrow">Views</h1>
              <span className="count">{views.data?.length ?? 0}</span>
            </div>

            {views.isLoading && <p className="status">Loading views…</p>}
            {views.isError && <p className="status status--error">Couldn't load views for this version.</p>}

            {views.data?.length === 0 && (
              <p className="hint">
                No views captured for this version. Start a device session above and capture a
                screen, or run <span className="mono">crawl snapshot</span> against a running app.
              </p>
            )}

            <div className="grid">
              {(views.data ?? []).map((view, index) => (
                // The delete control is a sibling of the card, not a child: a <button>
                // nested inside an <a> is invalid HTML, and browsers disagree about
                // which one a click lands on.
                <div
                  key={view.id}
                  className="card-slot"
                  style={{ animationDelay: `${Math.min(index, 12) * 25}ms` }}
                >
                  <Link to={`/views/${view.id}`} className="card">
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

                  <button
                    type="button"
                    className="card__delete"
                    aria-label={`Delete view ${view.slug || view.id}`}
                    title="Delete view"
                    onClick={() => setPendingDelete(view)}
                  >
                    ✕
                  </button>
                </div>
              ))}
            </div>

            <DeleteViewDialog view={pendingDelete} onClose={() => setPendingDelete(null)} />
          </>
        )}
      </main>
    </>
  );
}
