import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "./client";
import { useTokenToast, useToasts } from "../components/Toasts";
import type {
  App,
  AppVersion,
  CreateAppRequest,
  CreateAppVersionRequest,
  CreateDeviceSessionRequest,
  DeviceSession,
  Element,
  ScrollCaptureResult,
  SnapshotResult,
  UpdateElementRequest,
  UpdateViewRequest,
  View,
} from "./types";

export const keys = {
  apps: ["apps"] as const,
  versions: (appId: string) => ["versions", appId] as const,
  views: (versionId: string) => ["views", versionId] as const,
  view: (viewId: string) => ["view", viewId] as const,
  // The archived variant is a different response for the same view, so the flag has
  // to be in the key. Invalidate with the ["elements", viewId] prefix to hit both.
  elements: (viewId: string, includeArchived = false) => ["elements", viewId, includeArchived] as const,
  deviceSessions: ["device-sessions"] as const,
};

export function useApps() {
  return useQuery({ queryKey: keys.apps, queryFn: () => api.get<App[]>("/api/apps") });
}

export function useVersions(appId: string | undefined) {
  return useQuery({
    queryKey: keys.versions(appId ?? ""),
    queryFn: () => api.get<AppVersion[]>(`/api/apps/${appId}/versions`),
    enabled: Boolean(appId),
  });
}

export function useViews(versionId: string | undefined) {
  return useQuery({
    queryKey: keys.views(versionId ?? ""),
    queryFn: () => api.get<View[]>(`/api/app-versions/${versionId}/views`),
    enabled: Boolean(versionId),
  });
}

export function useView(viewId: string | undefined) {
  return useQuery({
    queryKey: keys.view(viewId ?? ""),
    queryFn: () => api.get<View>(`/api/views/${viewId}`),
    enabled: Boolean(viewId),
  });
}

/**
 * `includeArchived` returns ignored elements alongside active ones, so the detail page
 * can render both sections from a single request and partition them client-side.
 */
export function useElements(viewId: string | undefined, includeArchived = false) {
  return useQuery({
    queryKey: keys.elements(viewId ?? "", includeArchived),
    queryFn: () =>
      api.get<Element[]>(
        `/api/views/${viewId}/elements${includeArchived ? "?includeArchived=true" : ""}`,
      ),
    enabled: Boolean(viewId),
  });
}

/**
 * The backend keys apps by name, so posting an existing name returns that app
 * rather than failing — creating a duplicate is a no-op, not an error.
 */
export function useCreateApp() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (body: CreateAppRequest) => api.post<App>("/api/apps", body),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: keys.apps });
    },
  });
}

export function useCreateVersion(appId: string | undefined) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (body: CreateAppVersionRequest) =>
      api.post<AppVersion>(`/api/apps/${appId}/versions`, body),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: keys.versions(appId ?? "") });
    },
  });
}

// --- interactive device sessions ------------------------------------------

/**
 * Sessions live in the backend's memory, so the server is the only source of truth
 * for whether one is still open — hence a query rather than local state.
 */
export function useDeviceSessions() {
  return useQuery({
    queryKey: keys.deviceSessions,
    queryFn: () => api.get<DeviceSession[]>("/api/device-sessions"),
  });
}

export function useStartDeviceSession() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (body: CreateDeviceSessionRequest) =>
      api.post<DeviceSession>("/api/device-sessions", body),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: keys.deviceSessions });
    },
  });
}

/**
 * A capture may create a view or dedup into an existing one; either way the grid changes.
 *
 * Whatever it writes is named by Claude on the way in, so the response carries what that
 * cost — raised as a toast here rather than in the panel, because it is the only place
 * every capture passes through and the operator has usually moved on by the time it lands.
 *
 * A re-capture is where the wording earns its keep: it can now add the elements this pass
 * revealed and the last one didn't, and the operator has no other way to tell that from a
 * re-capture that changed nothing. When it changed nothing there is nothing to say, which
 * is also why the silent case is silent.
 */
export function useCaptureView(sessionId: string | undefined, versionId: string | undefined) {
  const queryClient = useQueryClient();
  const tokenToast = useTokenToast();
  const { push } = useToasts();
  return useMutation({
    mutationFn: (suggestedSlug: string) =>
      api.post<SnapshotResult>(`/api/device-sessions/${sessionId}/capture`, { suggestedSlug }),
    onSuccess: (result) => {
      const added = result.elementsAdded ?? 0;
      const message = result.created
        ? "Captured and analyzed screen"
        : `Re-captured a known screen · ${added} new element${added === 1 ? "" : "s"}`;
      if (result.tokenUsage) {
        tokenToast(message, result.tokenUsage);
      } else if (added > 0) {
        // No key, or a namer that fell back: the elements still landed, unnamed.
        push({ message, detail: "named element_N — no naming call was made" });
      }
      void queryClient.invalidateQueries({ queryKey: keys.views(versionId ?? "") });
      void queryClient.invalidateQueries({ queryKey: keys.view(result.viewId) });
      void queryClient.invalidateQueries({ queryKey: keys.deviceSessions });
    },
  });
}

/**
 * The scrolling capture: one click, several frames, one view. It takes tens of seconds and
 * moves the app on the device, so the panel keeps its own message for the wait; the toast
 * here is the record of what it cost and what it got, for after the operator has moved on.
 */
export function useCaptureScrollingView(
  sessionId: string | undefined,
  versionId: string | undefined,
) {
  const queryClient = useQueryClient();
  const tokenToast = useTokenToast();
  const { push } = useToasts();
  return useMutation({
    mutationFn: (suggestedSlug: string) =>
      api.post<ScrollCaptureResult>(`/api/device-sessions/${sessionId}/capture-scrolling`, {
        suggestedSlug,
      }),
    onSuccess: (result) => {
      const message =
        `Captured a scrolling screen · ${result.framesCaptured} frames · ` +
        `${result.elementsAdded} element${result.elementsAdded === 1 ? "" : "s"}`;
      if (result.tokenUsage) {
        tokenToast(message, result.tokenUsage);
      } else {
        push({ message, detail: "no naming call was made" });
      }
      void queryClient.invalidateQueries({ queryKey: keys.views(versionId ?? "") });
      void queryClient.invalidateQueries({ queryKey: keys.view(result.viewId) });
      void queryClient.invalidateQueries({ queryKey: keys.deviceSessions });
    },
  });
}

export function useEndDeviceSession() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (sessionId: string) => api.del(`/api/device-sessions/${sessionId}`),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: keys.deviceSessions });
    },
  });
}

/** The one write path M1 needs: crawler snapshots arrive unnamed. */
export function useUpdateView(viewId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (body: UpdateViewRequest) => api.patch<View>(`/api/views/${viewId}`, body),
    onSuccess: (updated) => {
      queryClient.setQueryData(keys.view(viewId), updated);
      void queryClient.invalidateQueries({ queryKey: keys.views(updated.appVersionId) });
    },
  });
}

/**
 * Permanent: `?purge=true` removes the view and its elements rather than archiving it.
 * That is the point — dedup ignores status, so an archived view would still absorb the
 * next capture of that screen. Callers confirm before calling this.
 */
export function useDeleteView(versionId: string | undefined) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (viewId: string) => api.del(`/api/views/${viewId}?purge=true`),
    onSuccess: (_result, viewId) => {
      // Drop the detail entry outright: refetching a deleted view would only 404.
      queryClient.removeQueries({ queryKey: keys.view(viewId) });
      queryClient.removeQueries({ queryKey: ["elements", viewId] });
      void queryClient.invalidateQueries({ queryKey: keys.views(versionId ?? "") });
    },
  });
}

export function useUpdateElement(viewId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: ({ id, ...body }: UpdateElementRequest & { id: string }) =>
      api.patch<Element>(`/api/elements/${id}`, body),
    onSuccess: () => {
      // Prefix match, so both the plain and includeArchived listings refresh.
      void queryClient.invalidateQueries({ queryKey: ["elements", viewId] });
      // A status change moves an element in or out of the backend's ACTIVE count,
      // which the view detail and the views grid both display.
      void queryClient.invalidateQueries({ queryKey: keys.view(viewId) });
      void queryClient.invalidateQueries({ queryKey: ["views"] });
    },
  });
}
