package com.agentictest.model

import kotlinx.serialization.Serializable

// ---------------------------------------------------------------------------
// Repository DTOs (shared by backend API, crawler upload, and web frontend)
// ---------------------------------------------------------------------------

@Serializable
data class BoundingBox(val x: Int, val y: Int, val width: Int, val height: Int)

@Serializable
data class AppDto(val id: String, val name: String, val platform: String)

@Serializable
data class CreateAppRequest(val name: String, val platform: String = "android")

@Serializable
data class AppVersionDto(val id: String, val appId: String, val label: String)

@Serializable
data class CreateAppVersionRequest(val label: String)

@Serializable
data class LocatorDto(
    val id: String,
    val strategy: LocatorStrategy,
    val value: String,
    val priority: Int,
    val successCount: Int = 0,
    val failureCount: Int = 0,
)

@Serializable
data class ElementDto(
    val id: String,
    val viewId: String,
    val slug: String,
    val description: String,
    val kind: ElementKind,
    val boundingBox: BoundingBox? = null,
    val status: ElementStatus = ElementStatus.ACTIVE,
    val locators: List<LocatorDto> = emptyList(),
)

@Serializable
data class ViewDto(
    val id: String,
    val appVersionId: String,
    val slug: String,
    val description: String,
    val fingerprint: String,
    val source: ViewSource,
    val status: ViewStatus = ViewStatus.ACTIVE,
    val screenshotBlob: String? = null,
    val pageSourceBlob: String? = null,
    val elementCount: Int = 0,
)

@Serializable
data class UpdateViewRequest(val slug: String? = null, val description: String? = null, val status: ViewStatus? = null)

@Serializable
data class UpdateElementRequest(
    val slug: String? = null,
    val description: String? = null,
    val kind: ElementKind? = null,
    val status: ElementStatus? = null,
)

@Serializable
data class CreateLocatorRequest(val strategy: LocatorStrategy, val value: String, val priority: Int)

@Serializable
data class UpdateLocatorRequest(val value: String? = null, val priority: Int? = null)

// ---------------------------------------------------------------------------
// Snapshot ingest (crawler -> backend)
// ---------------------------------------------------------------------------

@Serializable
data class SnapshotElement(
    val description: String,
    val kind: ElementKind,
    val boundingBox: BoundingBox? = null,
    val locators: List<CreateLocatorRequest>,
    /**
     * Suggested name for the element. Blank means "the crawler had nothing better to
     * offer" — ingest falls back to `element_N`. Defaulted so the CLI, which never
     * proposes names, keeps serializing the same payload it always did.
     */
    val slug: String = "",
)

/** Elements + fingerprint half of a snapshot; the xml/png blobs are sent as multipart parts. */
@Serializable
data class SnapshotManifest(
    val fingerprint: String,
    val suggestedSlug: String,
    val elements: List<SnapshotElement>,
    /**
     * Suggested description of the screen as a whole. Rendered once per view in the
     * planner's grounding context, above its element list — the cheapest place to put
     * context that would otherwise repeat on every element.
     */
    val viewDescription: String = "",
)

/**
 * What one Claude call cost, in tokens. Reported back to whoever triggered the action so
 * the spend is visible where it is incurred rather than only in the server log — the web
 * UI raises a toast from it.
 *
 * Cache tokens are carried separately because they are billed at different rates; a
 * caller that only wants a headline number adds all four.
 */
@Serializable
data class TokenUsage(
    val inputTokens: Long,
    val outputTokens: Long,
    val cacheReadTokens: Long = 0,
    val cacheCreationTokens: Long = 0,
)

/**
 * [tokenUsage] is null when the capture cost nothing: a re-capture that dedups (the
 * namer is skipped), or a backend running without `ANTHROPIC_API_KEY`. Absent rather
 * than zeroed, so "no call was made" stays distinguishable from "a call that used no
 * tokens", which is not a thing.
 */
@Serializable
data class SnapshotResult(
    val viewId: String,
    val created: Boolean,
    val fingerprint: String,
    val tokenUsage: TokenUsage? = null,
)

// ---------------------------------------------------------------------------
// Interactive device sessions (web UI -> backend -> Appium)
// ---------------------------------------------------------------------------

/**
 * With no [appPackage] the session attaches to whatever is already on screen, which is
 * the point of the manual flow: the operator drives the app by hand and captures the
 * screens worth keeping.
 */
@Serializable
data class CreateDeviceSessionRequest(
    val appVersionId: String,
    val appiumUrl: String = "http://127.0.0.1:4723",
    val appPackage: String? = null,
    val appActivity: String? = null,
)

@Serializable
data class DeviceSessionDto(
    val id: String,
    val appVersionId: String,
    val appiumUrl: String,
    val platformName: String,
    val deviceName: String? = null,
    val createdAt: Long,
    val lastUsedAt: Long,
    val captureCount: Int = 0,
)

/** The slug is a suggestion; ingest keeps it only when the fingerprint is new. */
@Serializable
data class CaptureRequest(val suggestedSlug: String)

// ---------------------------------------------------------------------------
// Planner API (test-library <-> backend)
// ---------------------------------------------------------------------------

@Serializable
data class ResolveRequest(
    val testKey: String,
    val nlName: String,
    val nlSteps: List<String>,
    /** Human app name (the runner's configured single app), resolved to an id server-side. */
    val appName: String,
    /** Version under test — supplied by the runner from CI/config, never authored in Markdown. */
    val appVersionLabel: String,
)

/** A repo slug resolved to its ordered locator candidates, sent alongside the plan. */
@Serializable
data class ResolvedElement(
    val ref: String,
    val kind: ElementKind,
    val locators: List<LocatorDto>,
)

@Serializable
data class ResolveResponse(
    val planId: String,
    val fromCache: Boolean,
    val plan: Plan,
    val resolvedElements: List<ResolvedElement>,
)

@Serializable
data class HealRequest(
    val failedStepId: String,
    val failureMessage: String,
    val pageSource: String? = null,
)

@Serializable
data class StepResultReport(
    val stepId: String,
    val usedLocatorId: String? = null,
    val passed: Boolean,
    val message: String? = null,
)

@Serializable
data class ReportRunRequest(
    val planId: String,
    val status: RunStatus,
    val healAttempts: Int,
    val stepResults: List<StepResultReport>,
)

@Serializable
data class StoredPlanDto(
    val id: String,
    val cacheKey: String,
    val testKey: String,
    val appVersionId: String,
    val status: PlanStatus,
    val generation: Int,
    val model: String,
    val createdAt: Long,
    val plan: Plan,
)

@Serializable
data class ApiError(val error: String, val detail: String? = null)
