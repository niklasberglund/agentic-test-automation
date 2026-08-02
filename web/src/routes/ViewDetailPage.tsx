import { useState } from "react";
import { Link, useNavigate, useParams } from "react-router-dom";
import { useElements, useUpdateElement, useUpdateView, useView } from "../api/hooks";
import { DeleteViewDialog } from "../components/DeleteViewDialog";
import { ElementList, type Reveal } from "../components/ElementList";
import { InlineEdit } from "../components/InlineEdit";
import { ScreenshotCanvas } from "../components/ScreenshotCanvas";

export function ViewDetailPage() {
  const { viewId } = useParams<{ viewId: string }>();
  const navigate = useNavigate();
  const view = useView(viewId);
  // One request for both sections; partitioned below. Fetching them separately
  // would let the two lists disagree mid-flight.
  const elements = useElements(viewId, true);
  const updateView = useUpdateView(viewId!);
  const updateElement = useUpdateElement(viewId!);

  // The one piece of cross-component state: which element is under inspection.
  // Hovering the table lights up its box, and hovering a box lights up its row.
  const [activeId, setActiveId] = useState<string | null>(null);
  const [showIgnored, setShowIgnored] = useState(false);
  const [confirmDelete, setConfirmDelete] = useState(false);
  // Clicking a box on the canvas reveals its row. Hovering can't do this: the pointer
  // sweeps across boxes on the way anywhere, and the list would scroll out from under
  // you the whole time.
  const [reveal, setReveal] = useState<Reveal | null>(null);

  if (view.isLoading) {
    return (
      <main className="page">
        <p className="status">Loading view…</p>
      </main>
    );
  }

  if (view.isError || !view.data) {
    return (
      <main className="page">
        <p className="status status--error">
          Couldn't load this view. <Link to="/repository">Back to the repository</Link>
        </p>
      </main>
    );
  }

  const data = view.data;
  const items = elements.data ?? [];

  // The backend serializes with encodeDefaults=false, so an ACTIVE element carries
  // no `status` field at all — the default is load-bearing, not defensive.
  const active = items.filter((element) => (element.status ?? "ACTIVE") === "ACTIVE");
  const ignored = items.filter((element) => (element.status ?? "ACTIVE") === "ARCHIVED");

  // An ignored element's row lives in a section that is collapsed by default, so
  // revealing it has to open that section first — otherwise the click does nothing
  // visible and reads as broken.
  const revealElement = (id: string) => {
    if (ignored.some((element) => element.id === id)) setShowIgnored(true);
    setReveal((previous) => ({ id, nonce: (previous?.nonce ?? 0) + 1 }));
  };

  const setIgnored = (id: string, next: boolean) =>
    updateElement.mutateAsync({ id, status: next ? "ARCHIVED" : "ACTIVE" });

  const backTo = `/repository?version=${data.appVersionId}`;

  return (
    <main className="page">
      <div className="crumb">
        <Link to={backTo}>repository</Link> › {data.slug || "unnamed view"}
      </div>

      <div className="title-row">
        <h1>{data.slug || "unnamed view"}</h1>
        <span className="badge badge--muted">{data.source.toLowerCase()}</span>
        <span className="title-row__actions">
          <button
            type="button"
            className="btn btn--danger-soft"
            onClick={() => setConfirmDelete(true)}
          >
            delete view
          </button>
        </span>
      </div>

      <DeleteViewDialog
        view={confirmDelete ? data : null}
        onClose={() => setConfirmDelete(false)}
        // This page is the deleted view — staying on it would only render a 404.
        onDeleted={() => navigate(backTo, { replace: true })}
      />

      <div className="detail">
        <div className="detail__canvas">
          <ScreenshotCanvas
            screenshotBlob={data.screenshotBlob}
            elements={active}
            ignoredElements={ignored}
            activeId={activeId}
            onActiveChange={setActiveId}
            onReveal={revealElement}
            // Both directions run off the same reveal: a click on either side brings the
            // other into view, which is what makes a fifteen-screen-tall capture navigable.
            reveal={reveal}
          />
        </div>

        <div className="detail__side">
          <div className="field">
            <span className="eyebrow field__label">Slug</span>
            <InlineEdit
              value={data.slug}
              placeholder="name this view"
              ariaLabel="View slug"
              onSave={(slug) => updateView.mutateAsync({ slug })}
            />
          </div>

          <div className="field">
            <span className="eyebrow field__label">Description</span>
            <InlineEdit
              value={data.description}
              placeholder="what does this screen do?"
              ariaLabel="View description"
              onSave={(description) => updateView.mutateAsync({ description })}
            />
          </div>

          <div className="digest">
            <div className="digest__item">
              <span className="eyebrow">Fingerprint</span>
              <span className="digest__value" title={data.fingerprint}>
                {data.fingerprint.slice(0, 12)}
              </span>
            </div>
            <div className="digest__item">
              <span className="eyebrow">Status</span>
              <span className="digest__value">{(data.status ?? "ACTIVE").toLowerCase()}</span>
            </div>
            {data.pageSourceBlob && (
              <div className="digest__item">
                <span className="eyebrow">Page source</span>
                <a className="digest__value" href={`/api/blobs/${data.pageSourceBlob}`} target="_blank" rel="noreferrer">
                  open xml
                </a>
              </div>
            )}
          </div>

          <section className="elements">
            <div className="elements__head">
              <h2 className="eyebrow">Elements</h2>
              {/* Active only — this is what the planner can ground against, and it
                  matches the backend's ViewDto.elementCount. */}
              <span className="count">{active.length}</span>
            </div>

            {elements.isLoading && <p className="status">Loading elements…</p>}
            {elements.isError && <p className="status status--error">Couldn't load elements.</p>}

            {elements.data && (
              <ElementList
                elements={active}
                activeId={activeId}
                onReveal={revealElement}
                onActiveChange={setActiveId}
                reveal={reveal}
                onRename={(id, slug) => updateElement.mutateAsync({ id, slug })}
                onDescribe={(id, description) => updateElement.mutateAsync({ id, description })}
                onSetIgnored={setIgnored}
              />
            )}
          </section>

          {ignored.length > 0 && (
            <section className="elements elements--ignored">
              <button
                type="button"
                className="elements__head elements__toggle"
                aria-expanded={showIgnored}
                onClick={() => setShowIgnored(!showIgnored)}
              >
                <span className="elements__caret" aria-hidden="true">
                  {showIgnored ? "▾" : "▸"}
                </span>
                <h2 className="eyebrow">Ignored</h2>
                <span className="count">{ignored.length}</span>
              </button>

              {showIgnored && (
                <>
                  {/* Saying what ignoring actually does is what makes it feel
                      reversible rather than destructive. */}
                  <p className="hint elements__note">
                    Hidden from the canvas and from planner grounding. Still stored, and
                    restorable at any time.
                  </p>
                  <ElementList
                    elements={ignored}
                    activeId={activeId}
                    onReveal={revealElement}
                    onActiveChange={setActiveId}
                    reveal={reveal}
                    onRename={(id, slug) => updateElement.mutateAsync({ id, slug })}
                    onDescribe={(id, description) => updateElement.mutateAsync({ id, description })}
                    ignored
                    onSetIgnored={setIgnored}
                  />
                </>
              )}
            </section>
          )}
        </div>
      </div>
    </main>
  );
}
