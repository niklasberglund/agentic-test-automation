package com.agentictest.test.exec

import com.agentictest.model.Action
import com.agentictest.model.Assertion
import com.agentictest.model.AssertionKind
import com.agentictest.model.Plan
import com.agentictest.model.PlanStep
import com.agentictest.model.ResolvedElement
import com.agentictest.model.StepResultReport
import com.agentictest.test.driver.UiDriver
import com.agentictest.test.tools.ToolRegistry

/** A step failed at runtime. Carries the failing step id and the partial results so far, for reporting. */
class StepExecutionException(
    val stepId: String,
    message: String,
    val partialResults: List<StepResultReport>,
) : RuntimeException(message)

/**
 * Runs a plan's DSL steps against a [UiDriver]. Every failure — including a failed assertion —
 * throws [StepExecutionException], carrying the step id and partial results the runner reports
 * before failing the JUnit test. Execution stops at the first failure; nothing is retried.
 */
class Executor(
    private val driver: UiDriver,
    private val resolver: LocatorResolver,
    resolvedElements: List<ResolvedElement>,
    private val tools: ToolRegistry = ToolRegistry.EMPTY,
) {
    private val byRef: Map<String, ResolvedElement> = resolvedElements.associateBy { it.ref }

    fun execute(plan: Plan): List<StepResultReport> {
        val results = mutableListOf<StepResultReport>()
        for (step in plan.steps) {
            val result = runCatching { executeStep(step) }
            if (result.isFailure) {
                val msg = result.exceptionOrNull()?.message ?: "step ${step.id} failed"
                results += StepResultReport(step.id, usedLocatorId = null, passed = false, message = msg)
                throw StepExecutionException(step.id, msg, results)
            }
            results += result.getOrThrow()
        }
        return results
    }

    private fun executeStep(step: PlanStep): StepResultReport {
        return when (step.action) {
            Action.TAP -> withElement(step) { it.tap(); ok(step, it) }
            Action.TYPE_TEXT -> withElement(step) {
                it.element.setText(step.inputData ?: "")
                ok(step, it)
            }
            Action.CLEAR_TEXT -> withElement(step) { it.clear(); ok(step, it) }
            Action.SCROLL_TO -> withElement(step) { it.scrollIntoView(); ok(step, it) }
            Action.PRESS_BACK -> { driver.pressBack(); StepResultReport(step.id, null, true) }
            Action.HIDE_KEYBOARD -> { driver.hideKeyboard(); StepResultReport(step.id, null, true) }
            Action.SWIPE -> StepResultReport(step.id, null, true) // gestures deferred; treated as no-op in M1
            Action.WAIT_FOR_VIEW -> waitForView(step)
            Action.ASSERT -> assertStep(step)
            Action.CALL_TOOL -> callTool(step)
        }
    }

    /**
     * Invoke a domain tool. The planner already checked that the ref exists and the arguments fit,
     * so a miss here means the plan outlived the code — a tool was renamed or deleted since it was
     * grounded, and the run must say exactly that rather than skip the step.
     *
     * Any exception out of the tool is an ordinary step failure. Tools reach real hardware and
     * real backends, so they throw for real reasons, and swallowing one would report a green step
     * that never happened.
     */
    private fun callTool(step: PlanStep): StepResultReport {
        val ref = step.toolRef ?: fail(step.id, "CALL_TOOL step has no toolRef")
        val tool = tools.find(ref)
            ?: fail(
                step.id,
                "step references unknown tool '$ref' — this suite registers " +
                    (tools.refs.sorted().joinToString(", ").ifEmpty { "no tools" }),
            )
        val result = runCatching { tool.invoke(step.toolArgs.orEmpty()) }.getOrElse { cause ->
            fail(step.id, "tool '$ref' failed: ${cause.message ?: cause.javaClass.simpleName}")
        }
        return StepResultReport(step.id, usedLocatorId = null, passed = true, toolOutput = result.summary)
    }

    private fun waitForView(step: PlanStep): StepResultReport {
        val viewSlug = step.expectedViewAfter
            ?: step.targetElementRef?.substringBefore('.')
            ?: fail(step.id, "WAIT_FOR_VIEW has no view to wait for")
        val anchors = byRef.values.filter { it.ref.substringBefore('.') == viewSlug }
        if (anchors.isEmpty()) fail(step.id, "no anchor elements known for view '$viewSlug'")
        val found = anchors.any { resolver.resolve(it) != null }
        if (!found) fail(step.id, "view '$viewSlug' did not appear")
        return StepResultReport(step.id, null, true)
    }

    private fun assertStep(step: PlanStep): StepResultReport {
        val assertion = step.assertion ?: fail(step.id, "ASSERT step has no assertion")
        val ref = assertion.targetElementRef ?: step.targetElementRef
        when (assertion.kind) {
            AssertionKind.NOT_VISIBLE -> {
                val resolved = ref?.let { byRef[it] } ?: fail(step.id, "assertion references unknown element '$ref'")
                if (resolver.isPresent(resolved)) fail(step.id, "expected '$ref' to be not visible, but it is present")
                return StepResultReport(step.id, null, true)
            }
            else -> {
                val resolution = resolveOrFail(step, ref, assertion)
                verify(step, assertion, resolution)
                return StepResultReport(step.id, resolution.locator.id, true)
            }
        }
    }

    private fun verify(step: PlanStep, assertion: Assertion, resolution: LocatorResolver.Resolution) {
        val el = resolution.element
        when (assertion.kind) {
            AssertionKind.VISIBLE -> Unit // resolving it proves visibility
            AssertionKind.ENABLED -> if (!el.isEnabled()) fail(step.id, "expected element to be enabled")
            AssertionKind.TEXT_EQUALS -> {
                val actual = el.readText()
                if (actual != assertion.expected) fail(step.id, "text '$actual' != expected '${assertion.expected}'")
            }
            AssertionKind.TEXT_CONTAINS -> {
                val actual = el.readText()
                if (!actual.contains(assertion.expected ?: "")) fail(step.id, "text '$actual' does not contain '${assertion.expected}'")
            }
            AssertionKind.NOT_VISIBLE -> Unit // handled earlier
        }
    }

    private fun resolveOrFail(step: PlanStep, ref: String?, @Suppress("UNUSED_PARAMETER") assertion: Assertion): LocatorResolver.Resolution {
        val resolved = ref?.let { byRef[it] } ?: fail(step.id, "assertion references unknown element '$ref'")
        return resolver.resolve(resolved) ?: fail(step.id, "could not locate '$ref'")
    }

    /** Resolve the step's targetElementRef and run [body] with the found element. */
    private inline fun withElement(step: PlanStep, body: (ElementCtx) -> StepResultReport): StepResultReport {
        val ref = step.targetElementRef ?: fail(step.id, "step ${step.action} has no targetElementRef")
        val resolved = byRef[ref] ?: fail(step.id, "step references unknown element '$ref'")
        val resolution = resolver.resolve(resolved) ?: fail(step.id, "could not locate '$ref'")
        return body(ElementCtx(resolution))
    }

    private fun ok(step: PlanStep, ctx: ElementCtx) = StepResultReport(step.id, ctx.locator.id, true)

    /** Small holder to give the inline lambda tap/clear/scroll plus locator id, keeping call sites terse. */
    class ElementCtx(private val resolution: LocatorResolver.Resolution) {
        val element get() = resolution.element
        val locator get() = resolution.locator
        fun tap() = resolution.element.tap()
        fun clear() = resolution.element.clear()
        fun scrollIntoView() = resolution.element.scrollIntoView()
    }

    private fun fail(stepId: String, message: String): Nothing = throw RuntimeException(message)
}
