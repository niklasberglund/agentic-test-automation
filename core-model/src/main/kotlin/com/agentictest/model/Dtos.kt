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
    /**
     * Stable identity of this element *across captures of the same screen*, which is what
     * lets a re-capture add newly-revealed elements instead of either duplicating the ones
     * already stored or discarding the new ones.
     *
     * Blank means "not reconcilable" — the element has nothing but the absolute-XPath
     * fallback to identify it, which encodes a sibling index valid only at the scroll
     * offset it was captured at. Ingest refuses to add those on a re-capture rather than
     * risk a duplicate. See `ElementIdentity` in crawler-core for how it is derived.
     */
    val identityKey: String = "",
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
 * What one model call cost, in tokens. Reported back to whoever triggered the action so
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
    /**
     * Which model spent them. Null when nothing recorded it — a summed usage whose parts
     * disagree, or a caller predating the field.
     *
     * It is here because the model became the operator's choice: "this capture cost 4.2k
     * tokens" answers nothing once the same action can cost that on one model and a tenth
     * of it on another, and the toast is the only place naming spend is ever seen.
     */
    val model: String? = null,
) {
    /**
     * Summing matters where one operator action makes several calls — a scrolling capture
     * names each frame's new elements separately. The operator pressed one button and is
     * owed one number.
     */
    operator fun plus(other: TokenUsage) = TokenUsage(
        inputTokens = inputTokens + other.inputTokens,
        outputTokens = outputTokens + other.outputTokens,
        cacheReadTokens = cacheReadTokens + other.cacheReadTokens,
        cacheCreationTokens = cacheCreationTokens + other.cacheCreationTokens,
        // Two calls on different models sum to a number no single model spent, so the sum
        // names none of them. In practice they always agree — one operator action reads the
        // setting once — and dropping the name in the rare case beats attributing the total
        // to whichever half happened to be first.
        model = model.takeIf { it == other.model },
    )
}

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
    /**
     * How many element rows this capture added. Equal to the manifest size on a created
     * view; on a re-capture it is the elements that were revealed this time and not last
     * time — zero for the ordinary case of capturing the same screen twice.
     *
     * Reported because additive ingest is otherwise invisible: without it a re-capture
     * that quietly gained nine list rows looks exactly like one that gained nothing.
     */
    val elementsAdded: Int = 0,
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

/**
 * A scrolling capture: read the screen, swipe, read again, until the screen stops
 * yielding elements it has not already given up. Every frame lands in the view the first
 * one created.
 */
@Serializable
data class ScrollCaptureRequest(
    val suggestedSlug: String,
    /**
     * Hard stop on the loop, so a screen that scrolls forever (an infinite feed, a swipe
     * that keeps revealing one more row) still ends. Reaching it is reported rather than
     * treated as success — the view holds a prefix of the screen, not the screen.
     */
    val maxFrames: Int = 12,
)

/** Why a scrolling capture stopped, which is the operator's cue for what to do next. */
enum class ScrollCaptureStop {
    /** A frame revealed nothing new: the end of the content, or a swipe that did nothing. */
    EXHAUSTED,

    /** [ScrollCaptureRequest.maxFrames] hit — there is probably more screen below. */
    FRAME_LIMIT,

    /**
     * A frame had no element in common with what was already stored, so it is a different
     * screen — the swipe navigated rather than scrolled. That frame is discarded; the
     * frames before it are kept.
     */
    LEFT_THE_SCREEN,
}

@Serializable
data class ScrollCaptureResult(
    val viewId: String,
    /** False when the first frame deduped into a view that already existed. */
    val created: Boolean,
    val fingerprint: String,
    /** Frames actually ingested, including the first. Never zero. */
    val framesCaptured: Int,
    val elementsAdded: Int,
    val stoppedBecause: ScrollCaptureStop,
    /** Summed across every frame that reached the model; null when none did. */
    val tokenUsage: TokenUsage? = null,
)

// ---------------------------------------------------------------------------
// Planner API (test-library <-> backend)
// ---------------------------------------------------------------------------

// ---------------------------------------------------------------------------
// Custom domain tools (test-library -> backend -> planner, and the web catalog)
// ---------------------------------------------------------------------------

/**
 * One argument of a [ToolDto]. [description] is what the planner reads to decide what to put
 * here, so it is worth writing as carefully as an element description — it is grounding data,
 * not documentation.
 *
 * [example] is optional and purely illustrative; it is rendered into the planner's context to
 * pin down a format ("2024-03-01", "mow") that prose struggles to convey.
 */
@Serializable
data class ToolParamDto(
    val name: String,
    val description: String,
    val required: Boolean = true,
    val example: String? = null,
)

/**
 * A domain tool the test suite makes available to the planner: something the app under test
 * cannot do to itself, like commanding the device the app controls or seeding a backend.
 *
 * Declared in the suite's own code (`AgenticTool` in `:test-library`), discovered at runtime and
 * sent with every [ResolveRequest]. The backend never executes one — it only grounds plans
 * against the manifest and keeps the last-seen copy so the web UI has a catalog to show.
 * Execution happens in the test process, which is the only place that can reach the domain.
 */
@Serializable
data class ToolDto(
    /** `namespace.tool`, e.g. `mower.dock`. Unique within an app version. */
    val ref: String,
    /** What the tool does, in the terms the Markdown would use. The planner grounds on this. */
    val description: String,
    val parameters: List<ToolParamDto> = emptyList(),
)

/**
 * A catalog row for the web UI: the tool as last registered, plus who is using it.
 *
 * [lastSeenAt] is when a resolve last carried this tool, which is how a tool that was deleted
 * from the suite stays visible-but-stale rather than silently disappearing — plans that call it
 * are still in the database, and a vanished tool is exactly what someone debugging needs to see.
 */
@Serializable
data class ToolCatalogEntryDto(
    val ref: String,
    val description: String,
    val parameters: List<ToolParamDto> = emptyList(),
    val appVersionId: String,
    val lastSeenAt: Long,
    /** Test keys of ACTIVE plans with a CALL_TOOL step naming this tool. */
    val usedByTests: List<String> = emptyList(),
)

/**
 * One entry of the curated model list the UI's two dropdowns are drawn from.
 *
 * [vision] gates the naming dropdown: a naming call is a screenshot plus an element table, and a
 * text-only model would name screens from the table alone — which is the outcome element naming
 * exists to avoid. It says nothing about the planner, which never sends an image.
 */
@Serializable
data class ModelOptionDto(
    /** The OpenRouter slug, e.g. `anthropic/claude-sonnet-5`. This is what gets stored and sent. */
    val slug: String,
    val label: String,
    val vision: Boolean,
)

/** The two model choices, global to the backend. Slugs, not catalog references — see ModelCatalog. */
@Serializable
data class ModelSettingsDto(
    val plannerModel: String,
    val namingModel: String,
)

@Serializable
data class ResolveRequest(
    val testKey: String,
    val nlName: String,
    val nlSteps: List<String>,
    /** Human app name (the runner's configured single app), resolved to an id server-side. */
    val appName: String,
    /** Version under test — supplied by the runner from CI/config, never authored in Markdown. */
    val appVersionLabel: String,
    /**
     * Domain tools this suite has registered. Sent on every resolve rather than configured
     * server-side: the tools *are* code on the runner's classpath, so the runner is the only
     * thing that can state them without drifting from what will actually execute.
     *
     * Defaulted empty so a suite with no tools serializes exactly the payload it always did.
     */
    val tools: List<ToolDto> = emptyList(),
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

/**
 * What happened to one step. The two blob hashes are captured **only for the step that failed**
 * — the screen as it actually was, which is the one thing the repository cannot tell you.
 * Null on every passing step, and also on a failing one whose device could not be read.
 */
@Serializable
data class StepResultReport(
    val stepId: String,
    val usedLocatorId: String? = null,
    val passed: Boolean,
    val message: String? = null,
    val failureScreenshotBlob: String? = null,
    val failurePageSourceBlob: String? = null,
    /**
     * What a CALL_TOOL step's tool reported back. Null for every other action, and for a tool
     * that failed — the reason is in [message] then. This is the only trace a tool step leaves:
     * unlike a UI step there is no screenshot that shows whether it worked.
     */
    val toolOutput: String? = null,
)

@Serializable
data class ReportRunRequest(
    val planId: String,
    val status: RunStatus,
    val stepResults: List<StepResultReport>,
    /**
     * Which invocation of the suite this run belonged to, from `AGENTIC_LAUNCH_ID`. Null when
     * the suite was started by hand — that is the ad-hoc path, and it is permanent.
     */
    val launchId: String? = null,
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
    /**
     * Why this attempt could not be grounded. Non-null exactly on [PlanStatus.FAILED] rows;
     * `plan` then holds whatever steps the model did produce, which is empty when it produced
     * none — the case that used to execute as a pass.
     */
    val error: String? = null,
)

/**
 * One row of the runs list. Deliberately cheap — no step detail, no plan JSON — so the list
 * stays one query regardless of how many steps the plans have.
 *
 * `stepCount` is the plan's length; `failedStepId` is the step that stopped the run. A PASSED
 * run attempted all of them, so the list can render "n of n" without loading the steps.
 */
@Serializable
data class ExecutionRunSummaryDto(
    val id: String,
    val planId: String,
    val testKey: String,
    val status: RunStatus,
    val createdAt: Long,
    val stepCount: Int,
    val failedStepId: String? = null,
    /**
     * The invocation of the suite this run belonged to, or null for a run started by hand. The
     * report reads it to tell a launch's runs from the ad-hoc ones rather than listing both.
     */
    val launchId: String? = null,
)

/**
 * A plan step joined to how it actually went. `description`/`action`/`targetElementRef` come
 * from the stored plan JSON, the rest from `step_results`.
 */
@Serializable
data class RunStepDto(
    val stepId: String,
    val description: String,
    val action: Action,
    val targetElementRef: String? = null,
    val inputData: String? = null,
    val passed: Boolean,
    val message: String? = null,
    val usedLocatorId: String? = null,
    /** Captured at the moment this step failed; served from `GET /api/blobs/{hash}`. */
    val failureScreenshotBlob: String? = null,
    val failurePageSourceBlob: String? = null,
    /** CALL_TOOL only: the tool that was invoked, the arguments it got, and what it reported. */
    val toolRef: String? = null,
    val toolArgs: Map<String, String>? = null,
    val toolOutput: String? = null,
)

/**
 * A run with its steps. `steps` holds only the steps that were **attempted** — execution stops
 * at the first failure, so a failed run has fewer steps than `stepCount`, and the difference is
 * the part of the plan that never ran. Neither passed nor failed is the honest reading of those,
 * which is why they are absent rather than reported as skipped.
 */
@Serializable
data class ExecutionRunDetailDto(
    val id: String,
    val planId: String,
    val testKey: String,
    val status: RunStatus,
    val createdAt: Long,
    val stepCount: Int,
    val failedStepId: String? = null,
    val appVersionId: String,
    val model: String,
    val generation: Int,
    val steps: List<RunStepDto>,
)

/**
 * What the *process* is doing, which is a different question from whether the tests passed.
 *
 * Derived from stored columns only, so it reads the same after a backend restart as it did
 * before one. The tests' verdict is the runs, and lives in [LaunchSummaryDto.passed]/[failed].
 */
@Serializable
enum class LaunchState {
    /** Spawned and not yet exited. */
    RUNNING,

    /** Exited; `exitCode` says how. Zero with no runs means the selection matched no tests. */
    EXITED,

    /** Never got as far as a process — `failure` says why. */
    FAILED_TO_START,

    /**
     * It started, and then the backend watching it stopped. Nothing recorded how it ended,
     * because the thing that would have noticed was gone. Its runs are still its runs — this
     * says the *process* is unaccounted for, not that they are.
     */
    UNKNOWN,
}

@Serializable
data class StartLaunchRequest(
    val appVersionId: String,
    /** Comma-separated tag selection, passed to the suite as `-Dagentic.tags`. Blank runs all. */
    val tags: String? = null,
)

/**
 * One invocation of the suite. `passed`/`failed` count the runs reported **so far** — a launch
 * being polled while it runs is the normal case, so these are a running tally rather than a
 * final score, and [state] is what says which.
 */
@Serializable
data class LaunchSummaryDto(
    val id: String,
    val appVersionId: String,
    val sequence: Int,
    val startedAt: Long,
    val trigger: String? = null,
    val tagSelection: String? = null,
    val finishedAt: Long? = null,
    val exitCode: Int? = null,
    val failure: String? = null,
    val state: LaunchState,
    val passed: Int,
    val failed: Int,
)

/**
 * A launch with the runs it has produced.
 *
 * `outputTail` is the last few hundred lines the process printed. It is the only thing that can
 * answer a launch that ended with no runs at all — a suite that died before reporting anything
 * leaves no other trace — and it is a tail, not a stream: the UI polls this route.
 */
@Serializable
data class LaunchDetailDto(
    val launch: LaunchSummaryDto,
    val runs: List<ExecutionRunSummaryDto>,
    val outputTail: List<String> = emptyList(),
)

@Serializable
data class ApiError(val error: String, val detail: String? = null)
