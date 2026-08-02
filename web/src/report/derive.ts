import type { RunStatus, RunSummary } from "../api/types";

/**
 * Everything this report can honestly compute from the run history the backend has today.
 *
 * The design it implements is organised around a *launch* — one invocation of the suite —
 * which the backend does not model (REPORTINGPLAN.md §1). Most of the report survives that
 * absence, because the questions it asks are per-test and answerable from a test's own runs:
 * how often does it pass, how long has it been like this, did it change since last time.
 *
 * What does **not** survive is anything comparing two launches as units ("5 passed, 3 failed
 * in #42"). Wherever this module offers a near-equivalent, the substitution is named in the
 * type — `latestPerTest`, not `latestLaunch` — so no page can quietly present one as the
 * other.
 *
 * Pure functions over the array the runs list already loads: no extra requests, and the
 * whole report re-derives from one query.
 */

/** How many runs of a test the trend ticks and pass rate look back over. */
export const WINDOW = 14;

export interface TestCase {
  testKey: string;
  /** This test's runs, newest first. */
  runs: RunSummary[];
  latest: RunSummary;
  /** Percent of the windowed runs that passed, 0–100. */
  passRate: number;
  /** Oldest first, capped at WINDOW — one tick per run. */
  trend: RunSummary[];
  /** How many consecutive runs, counting back from the latest, share its status. */
  streak: number;
  /**
   * Alternating rather than merely mixed. A test that failed once and has passed since is
   * fixed, not flaky; a test that changes verdict repeatedly without anyone touching it is
   * the thing worth flagging. Two or more transitions in the window is the bar.
   */
  flaky: boolean;
}

function statusOf(run: RunSummary): RunStatus {
  return run.status;
}

/** Groups the flat run history into one entry per test, worst pass rate first. */
export function toTestCases(runs: RunSummary[]): TestCase[] {
  const byKey = new Map<string, RunSummary[]>();
  for (const run of runs) {
    const list = byKey.get(run.testKey);
    if (list) list.push(run);
    else byKey.set(run.testKey, [run]);
  }

  const cases: TestCase[] = [];
  for (const [testKey, all] of byKey) {
    // The API returns newest first, but nothing in the contract promises it — sorting here
    // means every derived figure below is right regardless.
    const sorted = [...all].sort((a, b) => b.createdAt - a.createdAt);
    const window = sorted.slice(0, WINDOW);
    const passed = window.filter((run) => run.status === "PASSED").length;

    let streak = 1;
    while (streak < sorted.length && statusOf(sorted[streak]) === statusOf(sorted[0])) streak++;

    const oldestFirst = [...window].reverse();
    let transitions = 0;
    for (let i = 1; i < oldestFirst.length; i++) {
      if (statusOf(oldestFirst[i]) !== statusOf(oldestFirst[i - 1])) transitions++;
    }

    cases.push({
      testKey,
      runs: sorted,
      latest: sorted[0],
      passRate: Math.round((passed / window.length) * 100),
      trend: oldestFirst,
      streak,
      flaky: transitions >= 2,
    });
  }

  return cases.sort((a, b) => a.passRate - b.passRate || a.testKey.localeCompare(b.testKey));
}

export interface Delta {
  test: TestCase;
  /** The run before the latest one, absent for a test that has only ever run once. */
  previous?: RunSummary;
}

export interface Deltas {
  newlyFailing: Delta[];
  newlyFixed: Delta[];
  stillFailing: Delta[];
  /** Ran for the first time — neither a regression nor a fix, and worth its own mention. */
  firstRun: Delta[];
}

/**
 * What changed, per test, between its two most recent runs.
 *
 * B2 asks this of two consecutive *launches*. Without launches, a test's own previous run is
 * the closest honest question — and for the common case of a suite run end to end, it is the
 * same question. Where it differs is a test run alone from an IDE: that becomes the
 * comparison point, which is exactly what a launch id would prevent (REPORTINGPLAN.md §1).
 */
export function toDeltas(cases: TestCase[]): Deltas {
  const deltas: Deltas = { newlyFailing: [], newlyFixed: [], stillFailing: [], firstRun: [] };

  for (const test of cases) {
    const previous = test.runs[1];
    const entry: Delta = { test, previous };

    if (!previous) {
      deltas.firstRun.push(entry);
    } else if (test.latest.status === "FAILED" && previous.status === "PASSED") {
      deltas.newlyFailing.push(entry);
    } else if (test.latest.status === "PASSED" && previous.status === "FAILED") {
      deltas.newlyFixed.push(entry);
    } else if (test.latest.status === "FAILED") {
      deltas.stillFailing.push(entry);
    }
  }

  // Longest-broken first: a test failing for eight runs is a different problem from one
  // that broke last night, and the older one is likelier to be a real regression.
  deltas.stillFailing.sort((a, b) => b.test.streak - a.test.streak);
  return deltas;
}

export interface LatestPerTest {
  passed: number;
  failed: number;
  /** The newest run in the whole history — what "right now" is anchored to. */
  newest?: RunSummary;
}

/**
 * The verdict card's figure.
 *
 * Explicitly *not* "the latest launch": it is the latest result of each test case, which is
 * the same number whenever the suite last ran end to end and diverges when it didn't. The
 * name is the guardrail — see REPORTINGPLAN.md §1.
 */
export function latestPerTest(cases: TestCase[]): LatestPerTest {
  let passed = 0;
  let failed = 0;
  let newest: RunSummary | undefined;

  for (const test of cases) {
    if (test.latest.status === "PASSED") passed++;
    else failed++;
    if (!newest || test.latest.createdAt > newest.createdAt) newest = test.latest;
  }

  return { passed, failed, newest };
}

export interface DayBucket {
  /** Local calendar day, midnight, as an epoch millisecond value. */
  day: number;
  passed: number;
  failed: number;
}

/**
 * Runs bucketed by calendar day, oldest first.
 *
 * The trend chart B2 draws is per launch. A day is the substitute that needs no new data and
 * does not pretend to be one: it is a real axis, just a coarser one. Days with no runs are
 * omitted rather than drawn as zero — a gap in the axis is honest, a zero-height bar reads
 * as a day everything failed to run.
 */
export function toDayBuckets(runs: RunSummary[], limit = 30): DayBucket[] {
  const byDay = new Map<number, DayBucket>();

  for (const run of runs) {
    const date = new Date(run.createdAt);
    date.setHours(0, 0, 0, 0);
    const day = date.getTime();

    const bucket = byDay.get(day) ?? { day, passed: 0, failed: 0 };
    if (run.status === "PASSED") bucket.passed++;
    else bucket.failed++;
    byDay.set(day, bucket);
  }

  return [...byDay.values()].sort((a, b) => a.day - b.day).slice(-limit);
}

/** The most common failing step across a test's history — a cheap "where does it break". */
export function commonFailingStep(test: TestCase): string | null {
  const counts = new Map<string, number>();
  for (const run of test.runs) {
    if (run.status !== "FAILED" || !run.failedStepId) continue;
    counts.set(run.failedStepId, (counts.get(run.failedStepId) ?? 0) + 1);
  }

  let best: string | null = null;
  let bestCount = 0;
  for (const [stepId, count] of counts) {
    if (count > bestCount) {
      best = stepId;
      bestCount = count;
    }
  }
  return best;
}

const RELATIVE = new Intl.RelativeTimeFormat(undefined, { numeric: "auto" });

/** Results are read at a glance; an absolute timestamp makes you do arithmetic. */
export function ago(at: number): string {
  const seconds = Math.round((at - Date.now()) / 1000);
  const [value, unit]: [number, Intl.RelativeTimeFormatUnit] =
    Math.abs(seconds) < 60
      ? [seconds, "second"]
      : Math.abs(seconds) < 3600
        ? [Math.round(seconds / 60), "minute"]
        : Math.abs(seconds) < 86400
          ? [Math.round(seconds / 3600), "hour"]
          : [Math.round(seconds / 86400), "day"];
  return RELATIVE.format(value, unit);
}

/** A test's display name until the suite reports one (REPORTINGPLAN.md §2). */
export function displayName(testKey: string): string {
  const words = testKey.replace(/[-_]+/g, " ").trim();
  return words.charAt(0).toUpperCase() + words.slice(1);
}
