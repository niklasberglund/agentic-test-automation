// Mirrors the wire contract in :core-model (Dtos.kt, Enums.kt). Kept hand-written
// rather than generated for M1 — if these drift, the API returns fields this file
// does not know about, which is harmless, or omits ones it does, which is not.
//
// The backend serializes with `encodeDefaults = false`, so any Kotlin property that
// has a default is ABSENT from the JSON when it holds that default — an ACTIVE view
// carries no `status`, a view with no elements carries no `elementCount`. Those
// fields are optional here and must be defaulted at every use site.

export type ElementKind =
  | "BUTTON"
  | "INPUT"
  | "TEXT"
  | "IMAGE"
  | "CONTAINER"
  | "CHECKBOX"
  | "LINK"
  | "OTHER";

export type LocatorStrategy =
  | "ACCESSIBILITY_ID"
  | "RESOURCE_ID"
  | "UIAUTOMATOR"
  | "XPATH"
  | "CLASS_NAME";

export type ViewSource = "CRAWLER" | "MANUAL";
export type ViewStatus = "ACTIVE" | "ARCHIVED";
/**
 * `ARCHIVED` is what the UI calls **Ignored**: hidden from the element list, the
 * screenshot canvas and planner grounding, but still stored and restorable.
 */
export type ElementStatus = "ACTIVE" | "ARCHIVED";

export interface BoundingBox {
  x: number;
  y: number;
  width: number;
  height: number;
}

export interface App {
  id: string;
  name: string;
  platform: string;
}

/** `platform` has a Kotlin default of "android", but we always send it explicitly. */
export interface CreateAppRequest {
  name: string;
  platform: string;
}

export interface AppVersion {
  id: string;
  appId: string;
  label: string;
}

export interface CreateAppVersionRequest {
  label: string;
}

/**
 * A live Appium session the backend holds open while the operator drives the app by
 * hand. Process-scoped on the server — a backend restart drops it.
 */
export interface DeviceSession {
  id: string;
  appVersionId: string;
  appiumUrl: string;
  platformName: string;
  deviceName?: string | null;
  createdAt: number;
  lastUsedAt: number;
  captureCount?: number;
}

export interface CreateDeviceSessionRequest {
  appVersionId: string;
  appiumUrl?: string;
  appPackage?: string | null;
  appActivity?: string | null;
}

/**
 * What one model call cost. The cache counts have Kotlin defaults of 0, so they are
 * absent from the JSON unless non-zero — default them at every use site.
 */
export interface TokenUsage {
  inputTokens: number;
  outputTokens: number;
  cacheReadTokens?: number;
  cacheCreationTokens?: number;
  /**
   * Which model spent them. Absent when nothing recorded it. Worth showing because the
   * model is the operator's choice now: the same capture costs very different amounts on
   * Opus and on Haiku, and the toast is the only place naming spend is ever seen.
   */
  model?: string | null;
}

export interface SnapshotResult {
  viewId: string;
  created: boolean;
  fingerprint: string;
  /**
   * Absent when the capture cost nothing — a re-capture that deduped (naming is skipped)
   * or a backend running without `OPENROUTER_API_KEY`. Absence is why the toast only
   * appears for captures that actually spent tokens.
   */
  tokenUsage?: TokenUsage | null;
  /**
   * Element rows this capture added: the whole manifest for a new view, and on a
   * re-capture only what the view had not seen before. Zero is the ordinary outcome of
   * capturing the same screen twice.
   */
  elementsAdded?: number;
}

/** Why a scrolling capture stopped — the operator's cue for whether the view is complete. */
export type ScrollCaptureStop = "EXHAUSTED" | "FRAME_LIMIT" | "LEFT_THE_SCREEN";

export interface ScrollCaptureResult {
  viewId: string;
  created: boolean;
  fingerprint: string;
  framesCaptured: number;
  elementsAdded: number;
  stoppedBecause: ScrollCaptureStop;
  /** Summed over every frame that named something; absent when none did. */
  tokenUsage?: TokenUsage | null;
}

export interface Locator {
  id: string;
  strategy: LocatorStrategy;
  value: string;
  priority: number;
  successCount?: number;
  failureCount?: number;
}

export interface Element {
  id: string;
  viewId: string;
  slug: string;
  description: string;
  kind: ElementKind;
  boundingBox?: BoundingBox | null;
  status?: ElementStatus;
  locators?: Locator[];
}

export interface View {
  id: string;
  appVersionId: string;
  slug: string;
  description: string;
  fingerprint: string;
  source: ViewSource;
  status?: ViewStatus;
  screenshotBlob?: string | null;
  pageSourceBlob?: string | null;
  elementCount?: number;
}

export interface UpdateViewRequest {
  slug?: string;
  description?: string;
  status?: ViewStatus;
}

export interface UpdateElementRequest {
  slug?: string;
  description?: string;
  kind?: ElementKind;
  status?: ElementStatus;
}

export interface ApiError {
  error: string;
  detail: string | null;
}

// --- domain tools --------------------------------------------------------
//
// Mirrors `ToolParamDto` / `ToolCatalogEntryDto` in `:core-model`, served by
// `GET /api/app-versions/{id}/tools`. See AGENTS.md, "Custom domain tools".

export interface ToolParam {
  name: string;
  description: string;
  /** Kotlin default is `true`, so an absent field means required. */
  required?: boolean;
  example?: string | null;
}

/**
 * A tool as the test suite last registered it, plus who calls it.
 *
 * `lastSeenAt` is how a stale entry is legible: rows are never deleted, so a tool removed from
 * the suite stays listed with an old timestamp rather than vanishing while plans still name it.
 */
export interface ToolCatalogEntry {
  ref: string;
  description: string;
  parameters?: ToolParam[];
  appVersionId: string;
  lastSeenAt: number;
  usedByTests?: string[];
}

// --- execution runs ------------------------------------------------------
//
// Mirrors `ExecutionRunSummaryDto` / `ExecutionRunDetailDto` in `:core-model`, served by
// `GET /api/execution-runs` and `/{id}`. Runs are written by the test library, never by
// this UI — there is no mutation path here. See AGENTS.md, "Visualizing runs".

/**
 * Two outcomes only. Plans are never re-planned at runtime, so a run either did what the
 * reviewed plan said or it didn't — there is no "passed, but the mapping was rewritten".
 */
export type RunStatus = "PASSED" | "FAILED";

export type PlanAction =
  | "TAP"
  | "TYPE_TEXT"
  | "CLEAR_TEXT"
  | "SCROLL_TO"
  | "SWIPE"
  | "PRESS_BACK"
  | "HIDE_KEYBOARD"
  | "WAIT_FOR_VIEW"
  | "ASSERT"
  | "CALL_TOOL";

export type PlanStatus = "ACTIVE" | "INVALIDATED" | "FAILED";

/**
 * One stored plan. The report only reads FAILED ones — an attempt that could not be grounded,
 * which is the single bad outcome with no run attached to it.
 *
 * `error` is non-null exactly on those, and `plan.steps` then holds whatever the model did
 * produce: empty when it produced nothing, which is what "the repository has no screen this
 * test is about" looks like from here.
 */
export interface StoredPlan {
  id: string;
  cacheKey: string;
  testKey: string;
  appVersionId: string;
  status: PlanStatus;
  generation: number;
  model: string;
  createdAt: number;
  plan: { steps: { id: string; description: string; action: PlanAction }[] };
  error?: string | null;
}

/** One row of the runs list. Deliberately cheap: no step detail, no plan JSON. */
export interface RunSummary {
  id: string;
  planId: string;
  testKey: string;
  status: RunStatus;
  createdAt: number;
  stepCount: number;
  failedStepId?: string | null;
  /**
   * The invocation of the suite this run belonged to, or absent for a run started by hand.
   * That ad-hoc bucket is permanent — an IDE run has no launch and never will.
   */
  launchId?: string | null;
}

/**
 * What the suite *process* is doing, which is a different question from whether the tests
 * passed. `EXITED` with a zero code and no runs is a real outcome — usually a tag selection
 * that matched nothing — and has to read as one rather than as a launch still starting up.
 */
export type LaunchState = "RUNNING" | "EXITED" | "FAILED_TO_START" | "UNKNOWN";

/**
 * One invocation of the suite. `passed`/`failed` are a running tally counted from the runs
 * reported so far, not a stored verdict — `state` is what says whether they are final.
 */
export interface LaunchSummary {
  id: string;
  appVersionId: string;
  sequence: number;
  startedAt: number;
  /** The command line, free text. */
  trigger?: string | null;
  tagSelection?: string | null;
  finishedAt?: number | null;
  exitCode?: number | null;
  failure?: string | null;
  state: LaunchState;
  passed: number;
  failed: number;
}

export interface LaunchDetail {
  launch: LaunchSummary;
  runs: RunSummary[];
  /**
   * The last few hundred lines the suite printed. The only account of a launch that ended
   * without reporting a single run — kept only for the launch currently in flight.
   */
  outputTail?: string[];
}

/**
 * A step of the plan joined to how it actually went. `targetElementRef` is the
 * `view.element` slug the planner emitted; the storyboard resolves it against the
 * repository to find the screenshot to draw.
 */
export interface RunStep {
  stepId: string;
  description: string;
  action: PlanAction;
  targetElementRef?: string | null;
  inputData?: string | null;
  passed: boolean;
  message?: string | null;
  /** Which locator actually resolved — the input to locator health. */
  usedLocatorId?: string | null;
  /**
   * The screen as it actually was, captured at the moment this step failed. Set only on the
   * failing step, and null even there if the device could no longer be read. Blob hashes —
   * fetch through `blobUrl()`.
   */
  failureScreenshotBlob?: string | null;
  failurePageSourceBlob?: string | null;
  /**
   * CALL_TOOL only. A tool step has no screen, so `toolOutput` — what the tool reported — is
   * the entire record that it ran. Null on a tool step that failed; the reason is in `message`.
   */
  toolRef?: string | null;
  toolArgs?: Record<string, string> | null;
  toolOutput?: string | null;
}

export interface RunDetail extends RunSummary {
  appVersionId: string;
  model: string;
  generation: number;
  steps: RunStep[];
}

/**
 * One entry of the curated model list the settings dropdowns are drawn from.
 *
 * `vision` gates the naming dropdown only: element naming is driven by the screenshot, so a
 * text-only model there would quietly name elements from the hierarchy alone. The planner
 * never sends an image and can use anything.
 */
export interface ModelOption {
  slug: string;
  label: string;
  vision: boolean;
}

/** The two model choices, global to the backend. OpenRouter slugs. */
export interface ModelSettings {
  plannerModel: string;
  namingModel: string;
}
