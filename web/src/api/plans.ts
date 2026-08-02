import { useQuery } from "@tanstack/react-query";
import { api } from "./client";
import type { StoredPlan } from "./types";

/**
 * Stored plans, read only for their failures.
 *
 * A planning failure is the one bad outcome that produces no run: the resolve 422s, the test
 * errors, and nothing reaches `/api/execution-runs` — so every other panel in this report is
 * blind to it. The backend records the attempt as a FAILED plan row precisely so it has
 * somewhere to be seen.
 *
 * Like runs, these are history and never mutate, so nothing here refetches.
 */
export const planKeys = {
  failures: ["plans", "failed"] as const,
};

export function usePlanFailures() {
  return useQuery({
    queryKey: planKeys.failures,
    queryFn: () => api.get<StoredPlan[]>("/api/plans?status=FAILED"),
  });
}
