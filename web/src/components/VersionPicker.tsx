import { useSearchParams } from "react-router-dom";
import { useApps, useVersions } from "../api/hooks";
import type { App, AppVersion } from "../api/types";
import type { UseQueryResult } from "@tanstack/react-query";
import type { ReactNode } from "react";

export interface AppVersionSelection {
  apps: UseQueryResult<App[]>;
  versions: UseQueryResult<AppVersion[]>;
  appId: string | undefined;
  versionId: string | undefined;
  select: (key: "app" | "version", value: string) => void;
}

/**
 * Which app version the page is looking at, held in the query string.
 *
 * In the URL rather than in React state so a version is linkable and survives a reload —
 * "the tools registered for 1.0" is a thing you send someone. Both ids fall back to the
 * first available, so a fresh visit shows something instead of an empty page.
 */
export function useAppVersionSelection(): AppVersionSelection {
  const [params, setParams] = useSearchParams();
  const apps = useApps();
  const appId = params.get("app") ?? apps.data?.[0]?.id;
  const versions = useVersions(appId);
  const versionId = params.get("version") ?? versions.data?.[0]?.id;

  function select(key: "app" | "version", value: string) {
    const next = new URLSearchParams(params);
    next.set(key, value);
    // Picking a different app invalidates the chosen version.
    if (key === "app") next.delete("version");
    setParams(next, { replace: true });
  }

  return { apps, versions, appId, versionId, select };
}

/**
 * The two rail dropdowns. `afterApp`/`afterVersion` are slots for a page's own controls, which
 * belong *between* the selects they act on — the views page puts its "+ app" / "+ version"
 * buttons there, while the tools page, which cannot create anything, passes neither.
 */
export function VersionPicker({
  selection,
  afterApp,
  afterVersion,
}: {
  selection: AppVersionSelection;
  afterApp?: ReactNode;
  afterVersion?: ReactNode;
}) {
  const { apps, versions, appId, versionId, select } = selection;

  return (
    <>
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

      {afterApp}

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

      {afterVersion}
    </>
  );
}
