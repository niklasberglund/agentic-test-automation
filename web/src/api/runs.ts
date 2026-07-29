import { useQuery } from "@tanstack/react-query";
import type { RunDetail, RunSummary } from "./types";

/* ---------------------------------------------------------------------------
   PLACEHOLDER DATA — this is the only file that knows runs aren't real yet.

   The backend collects everything below on every test run (`execution_runs` +
   `step_results`, written by `POST /api/execution-runs`), but there is no route to
   read it back. Until `GET /api/execution-runs` and `/{id}` exist, these hooks serve
   a fixture so the pages can be built and looked at.

   To go live, replace the two queryFns with `api.get(...)` and delete the fixture.
   Nothing else in the UI changes — the components only ever see the types.

   The fixture is not decoration: it mirrors the real plan for
   `user-can-log-in-with-valid-credentials`, so the storyboard resolves against
   actually-captured views and draws actual screenshots. The FAILED row is invented,
   because a run has to be broken on purpose to produce one and that state needed to
   be designed before it happens.
   --------------------------------------------------------------------------- */

/**
 * The app version the fixture's refs belong to (My Demo App 1.0 on this machine).
 * A run detail page falls back to `?version=<id>` when this doesn't resolve, which
 * is what happens on any other machine — the storyboard then shows unresolved
 * frames rather than breaking.
 */
const FIXTURE_APP_VERSION = "av_67a70b00b5e242629fd83418";

const PLAN_STEPS: Array<Omit<RunDetail["steps"][number], "passed" | "message">> = [
  { stepId: "s1", description: "open the navigation drawer", action: "TAP", targetElementRef: "landing.menu_button" },
  { stepId: "s2", description: "tap 'Log In' menu entry", action: "TAP", targetElementRef: "menu.login_menu_item" },
  {
    stepId: "s3",
    description: "enter the username",
    action: "TYPE_TEXT",
    targetElementRef: "login.username_field",
    inputData: "bob@example.com",
  },
  {
    stepId: "s4",
    description: "enter the password",
    action: "TYPE_TEXT",
    targetElementRef: "login.password_field",
    inputData: "10203040",
  },
  { stepId: "s5", description: "tap the login button", action: "TAP", targetElementRef: "login.login_button" },
  {
    stepId: "s6",
    description: "wait for the product catalog to appear",
    action: "WAIT_FOR_VIEW",
    targetElementRef: "landing.products_heading",
  },
  {
    stepId: "s7",
    description: "verify Sauce Labs Backpack is listed",
    action: "ASSERT",
    targetElementRef: "landing.backpack_black_title",
  },
];

const allPassed = () => PLAN_STEPS.map((step) => ({ ...step, passed: true }));

/** Everything after the failure is never attempted, so it is neither passed nor failed. */
const failedAt = (stepId: string, message: string) => {
  const index = PLAN_STEPS.findIndex((step) => step.stepId === stepId);
  return PLAN_STEPS.slice(0, index + 1).map((step) => ({
    ...step,
    passed: step.stepId !== stepId,
    message: step.stepId === stepId ? message : undefined,
  }));
};

const RUNS: RunDetail[] = [
  {
    id: "run_d5f6aa81787245acae4eb7ce",
    planId: "plan_0d3aed493ee0452aa72fa486",
    testKey: "user-can-log-in-with-valid-credentials",
    status: "PASSED",
    createdAt: Date.parse("2026-07-29T10:55:30"),
    stepCount: 7,
    appVersionId: FIXTURE_APP_VERSION,
    model: "claude-opus-5",
    generation: 1,
    steps: allPassed(),
  },
  {
    id: "run_fixture_failed",
    planId: "plan_0d3aed493ee0452aa72fa486",
    testKey: "user-can-log-in-with-valid-credentials",
    status: "FAILED",
    createdAt: Date.parse("2026-07-29T10:38:12"),
    stepCount: 7,
    failedStepId: "s5",
    appVersionId: FIXTURE_APP_VERSION,
    model: "claude-opus-5",
    generation: 1,
    steps: failedAt("s5", "no locator resolved for login.login_button within 5000ms"),
  },
];

export const runKeys = {
  runs: ["runs"] as const,
  run: (runId: string) => ["run", runId] as const,
};

export function useRuns() {
  return useQuery({
    queryKey: runKeys.runs,
    // → api.get<RunSummary[]>("/api/execution-runs")
    queryFn: async (): Promise<RunSummary[]> => RUNS,
  });
}

export function useRun(runId: string | undefined) {
  return useQuery({
    queryKey: runKeys.run(runId ?? ""),
    // → api.get<RunDetail>(`/api/execution-runs/${runId}`)
    queryFn: async (): Promise<RunDetail | undefined> => RUNS.find((run) => run.id === runId),
    enabled: Boolean(runId),
  });
}
