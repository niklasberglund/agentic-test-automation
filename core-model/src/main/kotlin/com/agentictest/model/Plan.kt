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
