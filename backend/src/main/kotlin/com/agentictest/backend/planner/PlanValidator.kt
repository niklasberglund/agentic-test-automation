package com.agentictest.backend.planner

import com.agentictest.backend.repo.RepoView
import com.agentictest.model.Action
import com.agentictest.model.ElementKind
import com.agentictest.model.PlanStep

/** Raised when a plan cannot be grounded against the ACTIVE repository even after a retry. */
class UngroundableStepException(message: String) : RuntimeException(message)

/**
 * The main defense against hallucinated targets: every `targetElementRef` must resolve to an
 * ACTIVE element, and TYPE_TEXT targets must be INPUT-kind. Returns a human-readable list of
 * problems (empty = valid) that is fed back to the model on the one allowed retry.
 */
object PlanValidator {

    fun validate(steps: List<PlanStep>, repo: List<RepoView>): List<String> {
        val byRef: Map<String, ElementKind> = repo.flatMap { it.elements }.associate { it.ref to it.kind }
        val problems = mutableListOf<String>()

        steps.forEach { step ->
            val ref = step.targetElementRef
            val stepNeedsTarget = step.action in TARGET_REQUIRED_ACTIONS ||
                (step.action == Action.ASSERT && step.assertion?.targetElementRef != null)

            val effectiveRef = when (step.action) {
                Action.ASSERT -> step.assertion?.targetElementRef ?: ref
                else -> ref
            }

            if (stepNeedsTarget && effectiveRef == null) {
                problems += "step ${step.id} (${step.action}) requires a targetElementRef but has none"
            } else if (effectiveRef != null) {
                val kind = byRef[effectiveRef]
                if (kind == null) {
                    problems += "step ${step.id} references unknown element '$effectiveRef' — it is not in the ELEMENT REPOSITORY"
                } else if (step.action == Action.TYPE_TEXT && kind != ElementKind.INPUT) {
                    problems += "step ${step.id} uses TYPE_TEXT on '$effectiveRef' which is $kind, not INPUT"
                }
            }

            if (step.action == Action.TYPE_TEXT && step.inputData.isNullOrEmpty()) {
                problems += "step ${step.id} (TYPE_TEXT) has no inputData"
            }
        }
        return problems
    }

    private val TARGET_REQUIRED_ACTIONS = setOf(
        Action.TAP, Action.TYPE_TEXT, Action.CLEAR_TEXT, Action.SCROLL_TO,
    )
}
