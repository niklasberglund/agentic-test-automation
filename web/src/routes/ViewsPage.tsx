import { useState } from "react";
import { Link } from "react-router-dom";
import { blobUrl } from "../api/client";
import { useViews } from "../api/hooks";
import type { View } from "../api/types";
import { CapturePanel } from "../components/CapturePanel";
import { DeleteViewDialog } from "../components/DeleteViewDialog";
import { NewAppDialog } from "../components/NewAppDialog";
import { NewVersionDialog } from "../components/NewVersionDialog";
import { RepositorySubnav } from "../components/RepositorySubnav";
import { isTallCapture } from "../components/tallCapture";
import { useAppVersionSelection, VersionPicker } from "../components/VersionPicker";

/**
 * One card's picture, always exactly one phone screen tall so the grid reads as a grid.
 *
 * A stitched scrolling capture is many screens tall; contained into the frame it would be
 * an unreadable sliver, so it is cropped to its top screenful and badged instead — the
 * whole picture is a click away on the detail page, which is where it can actually be
 * scrolled. Tallness is read off the loaded image because the repository stores no flag
 * for it (see `tallCapture`).
 */
function CardFrame({ blob }: { blob?: string | null }) {
  const [natural, setNatural] = useState<{ width: number; height: number } | null>(null);
  const tall = isTallCapture(natural);

  return (
    <div className="card__frame">
      {blob ? (
        <img
          src={blobUrl(blob)}
          alt=""
          loading="lazy"
          className={tall ? "is-tall" : undefined}
          onLoad={(event) =>
            setNatural({
              width: event.currentTarget.naturalWidth,
              height: event.currentTarget.naturalHeight,
            })
          }
        />
      ) : (
        <span className="card__frame--empty">no capture</span>
      )}

      {tall && (
        <span className="card__scrollable" title="Scrolling capture — taller than one screen">
          <span aria-hidden="true">↕</span> scrollable
        </span>
      )}
    </div>
  );
}

/**
 * The element repository: the ground truth every plan is grounded against.
 *
 * It sits inside the report rather than beside it because a failing test and the screen it
 * failed on are the same investigation — the storyboard links here, and the analytics page
 * sends you here when an element's locators are decaying.
 */
export function ViewsPage() {
  const [newAppOpen, setNewAppOpen] = useState(false);
  const [newVersionOpen, setNewVersionOpen] = useState(false);
  // Holding the view itself, not just its id, keeps the confirm text correct even as the
  // listing refetches underneath.
  const [pendingDelete, setPendingDelete] = useState<View | null>(null);

  const selection = useAppVersionSelection();
  const { apps, versions, appId, versionId, select } = selection;
  const views = useViews(versionId);

  return (
    <main className="page">
      <div className="page__head">
        <h1>Repository</h1>
        <VersionPicker
          selection={selection}
          afterApp={
            <button type="button" className="btn btn--rail" onClick={() => setNewAppOpen(true)}>
              + app
            </button>
          }
          afterVersion={
            <button
              type="button"
              className="btn btn--rail"
              disabled={!appId}
              onClick={() => setNewVersionOpen(true)}
            >
              + version
            </button>
          }
        />
        <RepositorySubnav />
      </div>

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

      {apps.isError && (
        <p className="status status--error">Can't reach the backend on /api. Is it running?</p>
      )}

      {apps.data?.length === 0 && (
        <p className="hint">
          No apps yet. Add one with <span className="mono">+ app</span> above, then add a
          version to capture screens into.
        </p>
      )}

      {appId && versions.data?.length === 0 && (
        <p className="hint">
          This app has no versions yet. Add one with <span className="mono">+ version</span>{" "}
          above — captured screens belong to a version.
        </p>
      )}

      {versionId && (
        <>
          <CapturePanel versionId={versionId} />

          <div className="page__head page__head--tight">
            <h2 className="eyebrow">Views</h2>
            <span className="count">{views.data?.length ?? 0}</span>
          </div>

          {views.isLoading && <p className="status">Loading views…</p>}
          {views.isError && (
            <p className="status status--error">Couldn't load views for this version.</p>
          )}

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
                <Link to={`/repository/views/${view.id}`} className="vcard">
                  <CardFrame blob={view.screenshotBlob} />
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
  );
}
