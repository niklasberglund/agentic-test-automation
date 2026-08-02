import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "./client";
import { runKeys } from "./runs";
import type { LaunchDetail, LaunchSummary } from "./types";

/**
 * Launches — one invocation of the suite, started from here.
 *
 * `POST /api/launches` spawns the Gradle task on the backend's machine; the suite then talks to
 * the backend over the same routes it uses when a human types the command, and its runs arrive
 * carrying the launch id. Nothing about the test executes in the browser or in the backend.
 *
 * This is the one place in the report that polls. `runs.ts` deliberately never refetches because
 * a run is history — that stays true. A launch in flight is not history yet, so the polling lives
 * here and stops the moment the process exits.
 */
export const launchKeys = {
  launches: ["launches"] as const,
  launch: (id: string) => ["launch", id] as const,
};

const POLL_MS = 2_000;

export function useLaunches() {
  return useQuery({
    queryKey: launchKeys.launches,
    queryFn: () => api.get<LaunchSummary[]>("/api/launches"),
    // Keeps refreshing only while something is live, so a settled report makes no requests.
    refetchInterval: (query) =>
      (query.state.data ?? []).some((launch) => launch.state === "RUNNING") ? POLL_MS : false,
  });
}

export function useLaunch(id: string | undefined) {
  return useQuery({
    queryKey: launchKeys.launch(id ?? ""),
    queryFn: () => api.get<LaunchDetail>(`/api/launches/${id}`),
    enabled: Boolean(id),
    refetchInterval: (query) =>
      query.state.data?.launch.state === "RUNNING" ? POLL_MS : false,
  });
}

/**
 * Starts the suite. Invalidates runs as well as launches: the run list is what every other page
 * derives its history from, and a launch that has begun will start adding to it.
 */
export function useStartLaunch() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (body: { appVersionId: string; tags?: string }) =>
      api.post<LaunchSummary>("/api/launches", body),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: launchKeys.launches });
      void queryClient.invalidateQueries({ queryKey: runKeys.runs });
    },
  });
}

export function useStopLaunch() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (id: string) => api.post<LaunchSummary>(`/api/launches/${id}/stop`, {}),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: launchKeys.launches });
      void queryClient.invalidateQueries({ queryKey: runKeys.runs });
    },
  });
}
