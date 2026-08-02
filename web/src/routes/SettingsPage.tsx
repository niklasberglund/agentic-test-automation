import { useEffect, useState } from "react";
import { useModelCatalog, useModelSettings, useUpdateModelSettings } from "../api/settings";
import type { ModelOption } from "../api/types";
import { RequestFailed } from "../api/client";

/**
 * The one page in the report that changes how the backend behaves rather than describing what it
 * did. It sits outside the five sections for that reason — see `TopBar`.
 *
 * Two settings, deliberately separate. Planning is a large text prompt run rarely, on a cache
 * miss; naming is a screenshot run on every capture. They have different costs and different
 * requirements, and the whole point of making them selectable was to be able to pay Opus prices
 * for one and not the other.
 */
export function SettingsPage() {
  const catalog = useModelCatalog();
  const settings = useModelSettings();
  const save = useUpdateModelSettings();

  const [plannerModel, setPlannerModel] = useState("");
  const [namingModel, setNamingModel] = useState("");

  // The form is seeded from the server once it answers, and then owned by the operator. Keying
  // off `data` rather than mirroring it on every render is what stops a background refetch from
  // discarding a half-typed slug.
  useEffect(() => {
    if (!settings.data) return;
    setPlannerModel(settings.data.plannerModel);
    setNamingModel(settings.data.namingModel);
  }, [settings.data]);

  const options = catalog.data ?? [];
  const dirty =
    Boolean(settings.data) &&
    (plannerModel !== settings.data?.plannerModel || namingModel !== settings.data?.namingModel);

  return (
    <main className="page">
      <div className="page__head">
        <h1>Settings</h1>
        <span className="meta">which model does the thinking, and how much it costs</span>
      </div>

      {settings.isLoading && <p className="status">Loading settings…</p>}
      {settings.isError && (
        <p className="status status--error">Couldn't load the current model settings.</p>
      )}

      {settings.data && (
        <form
          className="settings"
          onSubmit={(event) => {
            event.preventDefault();
            save.mutate({ plannerModel: plannerModel.trim(), namingModel: namingModel.trim() });
          }}
        >
          <ModelField
            label="Planner"
            hint={
              "Turns a test's Markdown into a plan grounded on the repository. Runs only on a " +
              "cache miss — a stored plan is replayed verbatim — so this is the expensive call " +
              "you make least often. Changing it re-plans every test, once."
            }
            options={options}
            value={plannerModel}
            onChange={setPlannerModel}
          />

          <ModelField
            label="Element naming"
            hint={
              "Names the elements of a screen from its screenshot at capture time. Runs on every " +
              "capture, and once per frame of a scrolling capture."
            }
            options={options.filter((option) => option.vision)}
            filteredNote="Only models that can read an image are listed: naming works from the screenshot."
            value={namingModel}
            onChange={setNamingModel}
          />

          <div className="settings__actions">
            <button className="btn btn--primary" type="submit" disabled={!dirty || save.isPending}>
              {save.isPending ? "Saving…" : "Save"}
            </button>
            {!dirty && !save.isPending && <span className="hint">No changes</span>}
            {save.isError && (
              <span className="status status--error">
                {save.error instanceof RequestFailed ? save.error.message : "Couldn't save."}
              </span>
            )}
          </div>

          <p className="hint">
            Both go through OpenRouter, so the backend needs{" "}
            <span className="mono">OPENROUTER_API_KEY</span>. Any OpenRouter slug works, not only
            the ones listed — the list is a shortlist of models known to support structured
            output, which both calls require.
          </p>
        </form>
      )}
    </main>
  );
}

/**
 * A dropdown over the shortlist plus a free-text slug, and they are one control: the select
 * writes into the same string the input shows. That is what makes "not in the list" an ordinary
 * state rather than a mode — the catalog goes stale the week a model ships, and an operator who
 * pastes a slug should not have to find a toggle first.
 */
function ModelField({
  label,
  hint,
  options,
  filteredNote,
  value,
  onChange,
}: {
  label: string;
  hint: string;
  options: ModelOption[];
  filteredNote?: string;
  value: string;
  onChange: (value: string) => void;
}) {
  const known = options.some((option) => option.slug === value);

  return (
    <section className="settings__field">
      <h2 className="eyebrow">{label}</h2>
      <p className="hint">{hint}</p>

      <select
        className="settings__select"
        value={known ? value : ""}
        onChange={(event) => onChange(event.target.value)}
      >
        <option value="" disabled>
          {known ? "" : `${value || "nothing selected"} — not in the list`}
        </option>
        {options.map((option) => (
          <option key={option.slug} value={option.slug}>
            {option.label} · {option.slug}
          </option>
        ))}
      </select>

      <input
        className="settings__slug mono"
        value={value}
        spellCheck={false}
        aria-label={`${label} model slug`}
        onChange={(event) => onChange(event.target.value)}
      />

      {filteredNote && <p className="hint settings__note">{filteredNote}</p>}
    </section>
  );
}
