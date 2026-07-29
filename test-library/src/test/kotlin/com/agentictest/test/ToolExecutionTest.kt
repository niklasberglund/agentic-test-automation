package com.agentictest.test

import com.agentictest.model.Action
import com.agentictest.model.ElementKind
import com.agentictest.model.LocatorDto
import com.agentictest.model.LocatorStrategy
import com.agentictest.model.PLAN_SCHEMA_VERSION
import com.agentictest.model.Plan
import com.agentictest.model.PlanStep
import com.agentictest.model.ResolvedElement
import com.agentictest.test.exec.Executor
import com.agentictest.test.exec.LocatorResolver
import com.agentictest.test.exec.StepExecutionException
import com.agentictest.test.tools.StubTool
import com.agentictest.test.tools.ToolParam
import com.agentictest.test.tools.ToolRegistry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** Executing a CALL_TOOL step: the tool runs, its report is kept, and its failures are real failures. */
class ToolExecutionTest {

    private val elements = listOf(
        ResolvedElement(
            ref = "login.login_button",
            kind = ElementKind.BUTTON,
            locators = listOf(LocatorDto("loc-btn", LocatorStrategy.RESOURCE_ID, "btn", 0)),
        ),
    )

    private fun plan(vararg steps: PlanStep) = Plan(PLAN_SCHEMA_VERSION, "t", "av", steps.toList())

    private fun executor(driver: FakeUiDriver, tools: ToolRegistry) =
        Executor(driver, LocatorResolver(driver, 10, 10), elements, tools)

    @Test
    fun `a tool step invokes the tool with its arguments and records what it reported`() {
        val start = StubTool(
            ref = "mower.start",
            parameters = listOf(ToolParam("zone", "which zone")),
            body = { args -> "mowing ${args.getValue("zone")}" },
        )
        val driver = FakeUiDriver()

        val results = executor(driver, ToolRegistry(listOf(start))).execute(
            plan(
                PlanStep("s1", "tap login", Action.TAP, targetElementRef = "login.login_button"),
                PlanStep(
                    "s2", "start mowing the front lawn", Action.CALL_TOOL,
                    toolRef = "mower.start", toolArgs = mapOf("zone" to "front_lawn"),
                ),
            ),
        )

        assertEquals(1, start.calls)
        assertTrue(results.all { it.passed })
        // The only trace a tool step leaves — there is no screenshot for it.
        assertEquals("mowing front_lawn", results[1].toolOutput)
        // Nothing on screen was located, so there is no locator to credit.
        assertEquals(null, results[1].usedLocatorId)
    }

    @Test
    fun `a tool taking no arguments gets an empty map, not null`() {
        val dock = StubTool("mower.dock", body = { args -> "docked with ${args.size} args" })
        executor(FakeUiDriver(), ToolRegistry(listOf(dock)))
            .execute(plan(PlanStep("s1", "send it home", Action.CALL_TOOL, toolRef = "mower.dock")))
        assertEquals(1, dock.calls)
    }

    /**
     * Tools reach real hardware and real backends, so they throw for real reasons. Swallowing one
     * would report a green step that never happened — the failure mode this framework is least
     * able to afford, since a tool step has no screenshot anyone could check it against.
     */
    @Test
    fun `a throwing tool fails the step and carries its message`() {
        val angry = StubTool("mower.dock", body = { throw IllegalStateException("mower is stuck on a rock") })
        val driver = FakeUiDriver()

        val error = assertThrows<StepExecutionException> {
            executor(driver, ToolRegistry(listOf(angry))).execute(
                plan(
                    PlanStep("s1", "tap login", Action.TAP, targetElementRef = "login.login_button"),
                    PlanStep("s2", "send it home", Action.CALL_TOOL, toolRef = "mower.dock"),
                ),
            )
        }

        assertEquals("s2", error.stepId)
        assertTrue(error.message!!.contains("mower is stuck on a rock"), error.message)
        // The step that succeeded before it is preserved, so the run still shows how far it got.
        assertEquals(2, error.partialResults.size)
        assertTrue(error.partialResults[0].passed)
        assertFalse(error.partialResults[1].passed)
        assertEquals(null, error.partialResults[1].toolOutput)
    }

    /**
     * The plan outliving the code: a tool was renamed or deleted since the plan was grounded. The
     * planner would re-plan on the next resolve, but a plan already in hand must say exactly what
     * is missing rather than skip the step and pass.
     */
    @Test
    fun `a tool the suite no longer registers fails the step and names what is available`() {
        val error = assertThrows<StepExecutionException> {
            executor(FakeUiDriver(), ToolRegistry(listOf(StubTool("mower.start")))).execute(
                plan(PlanStep("s1", "send it home", Action.CALL_TOOL, toolRef = "mower.dock")),
            )
        }
        assertTrue(error.message!!.contains("unknown tool 'mower.dock'"), error.message)
        assertTrue(error.message!!.contains("mower.start"), error.message)
    }

    @Test
    fun `a plan with tool steps run against a suite with no tools fails clearly`() {
        val error = assertThrows<StepExecutionException> {
            executor(FakeUiDriver(), ToolRegistry.EMPTY).execute(
                plan(PlanStep("s1", "send it home", Action.CALL_TOOL, toolRef = "mower.dock")),
            )
        }
        assertTrue(error.message!!.contains("no tools"), error.message)
    }
}
