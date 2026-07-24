import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "./client";
import type {
  App,
  AppVersion,
  Element,
  UpdateElementRequest,
  UpdateViewRequest,
  View,
} from "./types";

export const keys = {
  apps: ["apps"] as const,
  versions: (appId: string) => ["versions", appId] as const,
  views: (versionId: string) => ["views", versionId] as const,
  view: (viewId: string) => ["view", viewId] as const,
  elements: (viewId: string) => ["elements", viewId] as const,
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

export function useElements(viewId: string | undefined) {
  return useQuery({
    queryKey: keys.elements(viewId ?? ""),
    queryFn: () => api.get<Element[]>(`/api/views/${viewId}/elements`),
    enabled: Boolean(viewId),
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

export function useUpdateElement(viewId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: ({ id, ...body }: UpdateElementRequest & { id: string }) =>
      api.patch<Element>(`/api/elements/${id}`, body),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: keys.elements(viewId) });
    },
  });
}
