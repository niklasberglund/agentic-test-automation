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
 * What one Claude call cost. The cache counts have Kotlin defaults of 0, so they are
 * absent from the JSON unless non-zero — default them at every use site.
 */
export interface TokenUsage {
  inputTokens: number;
  outputTokens: number;
  cacheReadTokens?: number;
  cacheCreationTokens?: number;
}

export interface SnapshotResult {
  viewId: string;
  created: boolean;
  fingerprint: string;
  /**
   * Absent when the capture cost nothing — a re-capture that deduped (naming is skipped)
   * or a backend running without `ANTHROPIC_API_KEY`. Absence is why the toast only
   * appears for captures that actually spent tokens.
   */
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
