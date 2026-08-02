package com.agentictest.backend.planner

import com.agentictest.backend.repo.RepoView
import com.agentictest.model.Action
import com.agentictest.model.ElementKind
import com.agentictest.model.PlanStep
import com.agentictest.model.ToolDto

/**
 * Raised when a plan cannot be grounded against the ACTIVE repository even after a retry.
 *
 * [attempted] is what the model produced on the last try, kept so the stored failure can show
 * what it reached for rather than only what was wrong with it. It is empty when the model
 * returned no steps at all, which is itself the most common reason to be here.
 */
class UngroundableStepException(
    message: String,
    val attempted: List<PlanStep> = emptyList(),
) : RuntimeException(message)

/**
 * The main defense against hallucinated targets: every `targetElementRef` must resolve to an
 * ACTIVE element, and TYPE_TEXT targets must be INPUT-kind. Returns a human-readable list of
 * problems (empty = valid) that is fed back to the model on the one allowed retry.
 *
 * Tool refs get the same treatment, and for the same reason. What can be checked is existence
 * and argument shape; what cannot is whether calling `mower.dock` was the right reading of
 * "send it home". That judgement stays with the person who wrote the Markdown.
 */
object PlanValidator {

    fun validate(steps: List<PlanStep>, repo: List<RepoView>, tools: List<ToolDto> = emptyList()): List<String> {
        val byRef: Map<String, ElementKind> = repo.flatMap { it.elements }.associate { it.ref to it.kind }
        val toolsByRef: Map<String, ToolDto> = tools.associateBy { it.ref }
        val problems = mutableListOf<String>()

        // A plan with no steps is the failure this validator exists to catch, wearing its most
        // dangerous disguise: it grounds cleanly (there is nothing to ground), executes in zero
        // time, and reports PASSED. Asked to plan a login against a repository holding no login
        // screen, the model has nothing to map onto and returns exactly this. An empty step list
        // is never a correct reading of a test — a test that asserts nothing is not a test.
        if (steps.isEmpty()) {
            problems += "the plan has no steps — nothing in the ELEMENT REPOSITORY matches what " +
                "this test describes, so it cannot be grounded. Check the app version being " +
                "planned against holds the screens the test talks about."
        }

        steps.forEach { step ->
            if (step.action == Action.CALL_TOOL) {
                problems += validateToolStep(step, toolsByRef)
                return@forEach
            }
            if (step.toolRef != null) {
                problems += "step ${step.id} (${step.action}) sets toolRef but is not a CALL_TOOL step"
            }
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

    /**
     * A CALL_TOOL step is grounded when the tool exists, every required parameter is supplied,
     * and no argument is invented. Unknown arguments are an error rather than something to
     * ignore: a tool asked to do something with a parameter it does not have was almost
     * certainly mapped from an instruction it cannot actually carry out.
     */
    private fun validateToolStep(step: PlanStep, toolsByRef: Map<String, ToolDto>): List<String> {
        val ref = step.toolRef
            ?: return listOf("step ${step.id} (CALL_TOOL) has no toolRef")
        val tool = toolsByRef[ref]
            ?: return listOf(
                "step ${step.id} references unknown tool '$ref' — it is not in the DOMAIN TOOLS manifest",
            )

        val problems = mutableListOf<String>()
        val args = step.toolArgs.orEmpty()
        tool.parameters.filter { it.required && args[it.name].isNullOrBlank() }.forEach {
            problems += "step ${step.id} calls '$ref' without its required argument '${it.name}'"
        }
        val known = tool.parameters.map { it.name }.toSet()
        args.keys.filterNot { it in known }.sorted().forEach {
            problems += "step ${step.id} passes '$it' to '$ref', which has no such parameter"
        }
        if (step.targetElementRef != null) {
            problems += "step ${step.id} (CALL_TOOL) must not set targetElementRef — a tool acts outside the UI"
        }
        return problems
    }

    private val TARGET_REQUIRED_ACTIONS = setOf(
        Action.TAP, Action.TYPE_TEXT, Action.CLEAR_TEXT, Action.SCROLL_TO,
    )
}
