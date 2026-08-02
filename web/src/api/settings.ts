import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "./client";
import type { ModelOption, ModelSettings } from "./types";

/**
 * The two model choices, and the curated list they are picked from.
 *
 * Global rather than per app version: which model plans a test is a fact about how this backend
 * reaches a provider, not about an app. That is also why these are the only mutable settings the
 * UI has — everything else it can change (a slug, a description, an element's status) is
 * repository curation, and belongs to a version.
 *
 * The catalog never changes while the page is open, so it is cached indefinitely; the settings
 * are invalidated by their own mutation, which is the only thing that writes them.
 */
export const settingsKeys = {
  catalog: ["models"] as const,
  models: ["settings", "models"] as const,
};

export function useModelCatalog() {
  return useQuery({
    queryKey: settingsKeys.catalog,
    queryFn: () => api.get<ModelOption[]>("/api/models"),
    staleTime: Infinity,
  });
}

export function useModelSettings() {
  return useQuery({
    queryKey: settingsKeys.models,
    queryFn: () => api.get<ModelSettings>("/api/settings/models"),
  });
}

export function useUpdateModelSettings() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (settings: ModelSettings) =>
      api.put<ModelSettings>("/api/settings/models", settings),
    onSuccess: (saved) => {
      // Seed rather than refetch: the backend echoes exactly what it stored, including the
      // trimming it did, so the response *is* the new state.
      queryClient.setQueryData(settingsKeys.models, saved);
    },
  });
}
