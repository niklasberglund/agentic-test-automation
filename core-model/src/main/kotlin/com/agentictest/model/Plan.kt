package com.agentictest.model

import kotlinx.serialization.Serializable

/** Current version of the Plan JSON DSL. Participates in the plan cache key. */
const val PLAN_SCHEMA_VERSION: Int = 1

/**
 * A deterministic, executable test plan — the canonical artifact of the planner.
 *
 * This is the JSON DSL: what Claude emits (via structured output), what the backend
 * caches as `planJson`, what `/api/plans/resolve` returns, and what the executor runs.
 * It is keyed purely on repository slugs; locators travel alongside it in the resolve
 * response (see [com.agentictest.model.ResolvedElement]), never embedded here.
 */
@Serializable
data class Plan(
    val schemaVersion: Int,
    val testKey: String,
    val appVersionId: String,
    val steps: List<PlanStep>,
)

@Serializable
enum class Action {
    TAP,
    TYPE_TEXT,
    CLEAR_TEXT,
    SCROLL_TO,
    SWIPE,
    PRESS_BACK,
    HIDE_KEYBOARD,
    WAIT_FOR_VIEW,
    ASSERT,

    /**
     * Invoke a domain tool supplied by the test author — see [ToolDto].
     *
     * Deliberately a *plan step* rather than something the model calls at run time. A tool is
     * grounded once, at planning time, exactly like an element ref, and then replayed verbatim.
     * An agentic tool call inside a run would put an LLM in the execution path and break the
     * property the whole system rests on.
     */
    CALL_TOOL,
}

@Serializable
data class PlanStep(
    val id: String,
    val description: String,
    val action: Action,
    /** `view.element` slug into the element repository. Required for element-targeting actions. */
    val targetElementRef: String? = null,
    /** Literal text for TYPE_TEXT. */
    val inputData: String? = null,
    /** Assertion payload for ASSERT. */
    val assertion: Assertion? = null,
    /** View slug the app is expected to be on after this step (used for WAIT_FOR_VIEW / settle checks). */
    val expectedViewAfter: String? = null,
    /**
     * `namespace.tool` ref into the tool manifest the runner registered. Required for CALL_TOOL.
     * Shaped like an element ref on purpose: both are names the planner must ground, not invent.
     */
    val toolRef: String? = null,
    /** Arguments for [toolRef], keyed by parameter name. Omitted for a tool that takes none. */
    val toolArgs: Map<String, String>? = null,
)

@Serializable
enum class AssertionKind {
    VISIBLE,
    NOT_VISIBLE,
    TEXT_EQUALS,
    TEXT_CONTAINS,
    ENABLED,
}

@Serializable
data class Assertion(
    val kind: AssertionKind,
    val targetElementRef: String? = null,
    val expected: String? = null,
)
