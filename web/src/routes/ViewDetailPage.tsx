import { useState } from "react";
import { Link, useParams } from "react-router-dom";
import { useElements, useUpdateElement, useUpdateView, useView } from "../api/hooks";
import { ElementList } from "../components/ElementList";
import { InlineEdit } from "../components/InlineEdit";
import { Rail } from "../components/Rail";
import { ScreenshotCanvas } from "../components/ScreenshotCanvas";

export function ViewDetailPage() {
  const { viewId } = useParams<{ viewId: string }>();
  const view = useView(viewId);
  const elements = useElements(viewId);
  const updateView = useUpdateView(viewId!);
  const updateElement = useUpdateElement(viewId!);

  // The one piece of cross-component state: which element is under inspection.
  // Hovering the table lights up its box, and hovering a box lights up its row.
  const [activeId, setActiveId] = useState<string | null>(null);

  if (view.isLoading) {
    return (
      <>
        <Rail />
        <p className="status">Loading view…</p>
      </>
    );
  }

  if (view.isError || !view.data) {
    return (
      <>
        <Rail />
        <p className="status status--error">
          Couldn't load this view. <Link to="/views">Back to views</Link>
        </p>
      </>
    );
  }

  const data = view.data;
  const items = elements.data ?? [];

  return (
    <>
      <Rail>
        <Link to={`/views?version=${data.appVersionId}`} className="back">
          ← views
        </Link>
        <span className="rail__spacer" />
        <span className="count">{data.source.toLowerCase()}</span>
      </Rail>

      <main className="detail">
        <div className="detail__canvas">
          <ScreenshotCanvas
            screenshotBlob={data.screenshotBlob}
            elements={items}
            activeId={activeId}
            onActiveChange={setActiveId}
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
              <span className="count">{items.length}</span>
            </div>

            {elements.isLoading && <p className="status">Loading elements…</p>}
            {elements.isError && <p className="status status--error">Couldn't load elements.</p>}

            {elements.data && (
              <ElementList
                elements={items}
                activeId={activeId}
                onActiveChange={setActiveId}
                onRename={(id, slug) => updateElement.mutateAsync({ id, slug })}
                onDescribe={(id, description) => updateElement.mutateAsync({ id, description })}
              />
            )}
          </section>
        </div>
      </main>
    </>
  );
}
