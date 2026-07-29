import { useQuery } from "@tanstack/react-query";
import { api } from "./client";
import type { RunDetail, RunSummary } from "./types";

/**
 * Execution runs, written by the test library via `POST /api/execution-runs` and read back
 * through the two GET routes.
 *
 * A run is history: once reported it never changes, so nothing here invalidates or refetches.
 * The list is only ever stale in the sense that the suite may have run since it was loaded.
 */
export const runKeys = {
  runs: ["runs"] as const,
  run: (runId: string) => ["run", runId] as const,
};

export function useRuns() {
  return useQuery({
    queryKey: runKeys.runs,
    queryFn: () => api.get<RunSummary[]>("/api/execution-runs"),
  });
}

export function useRun(runId: string | undefined) {
  return useQuery({
    queryKey: runKeys.run(runId ?? ""),
    queryFn: () => api.get<RunDetail>(`/api/execution-runs/${runId}`),
    enabled: Boolean(runId),
  });
}
