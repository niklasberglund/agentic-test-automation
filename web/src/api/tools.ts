import { useQuery } from "@tanstack/react-query";
import { api } from "./client";
import type { ToolCatalogEntry } from "./types";

/**
 * The domain-tool catalog for one app version.
 *
 * Read-only, like runs and for the same reason: a tool is code in the test suite, and the
 * backend only learns about it when the suite runs and sends its manifest with a plan resolve.
 * There is deliberately no way to add one from here — a catalog that could claim a tool the
 * suite does not implement would ground plans onto something that cannot execute.
 */
export const toolKeys = {
  tools: (versionId: string) => ["tools", versionId] as const,
};

export function useTools(versionId: string | undefined) {
  return useQuery({
    queryKey: toolKeys.tools(versionId ?? ""),
    queryFn: () => api.get<ToolCatalogEntry[]>(`/api/app-versions/${versionId}/tools`),
    enabled: Boolean(versionId),
  });
}
