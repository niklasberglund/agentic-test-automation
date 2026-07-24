package com.agentictest.test

import com.agentictest.model.Action
import com.agentictest.model.Assertion
import com.agentictest.model.AssertionKind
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
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class ExecutorTest {

    private fun resolved(ref: String, kind: ElementKind, locId: String, value: String) = ResolvedElement(
        ref = ref,
        kind = kind,
        locators = listOf(LocatorDto(locId, LocatorStrategy.RESOURCE_ID, value, 0)),
    )

    private val elements = listOf(
        resolved("login.username_field", ElementKind.INPUT, "loc-user", "user"),
        resolved("login.login_button", ElementKind.BUTTON, "loc-btn", "btn"),
        resolved("products.list", ElementKind.CONTAINER, "loc-list", "list"),
    )

    private fun plan(vararg steps: PlanStep) = Plan(PLAN_SCHEMA_VERSION, "t", "av", steps.toList())

    private fun executor(driver: FakeUiDriver) = Executor(driver, LocatorResolver(driver, 10, 10), elements)

    @Test
    fun `runs a happy-path plan and records used locators`() {
        val driver = FakeUiDriver()
        val results = executor(driver).execute(
            plan(
                PlanStep("s1", "type user", Action.TYPE_TEXT, targetElementRef = "login.username_field", inputData = "alice"),
                PlanStep("s2", "tap login", Action.TAP, targetElementRef = "login.login_button", expectedViewAfter = "products"),
                PlanStep("s3", "products shown", Action.ASSERT, assertion = Assertion(AssertionKind.VISIBLE, "products.list")),
            ),
        )

        assertEquals(3, results.size)
        assertTrue(results.all { it.passed })
        assertEquals("loc-user", results[0].usedLocatorId)
        assertEquals("alice", driver.element("user").currentText)
        assertTrue(driver.element("btn").actions.contains("tap"))
    }

    @Test
    fun `a missing element fails the step and preserves partial results`() {
        val driver = FakeUiDriver()
        driver.missing += "btn"
        val ex = assertThrows<StepExecutionException> {
            executor(driver).execute(
                plan(
                    PlanStep("s1", "type user", Action.TYPE_TEXT, targetElementRef = "login.username_field", inputData = "alice"),
                    PlanStep("s2", "tap login", Action.TAP, targetElementRef = "login.login_button"),
                ),
            )
        }
        assertEquals("s2", ex.stepId)
        assertEquals(2, ex.partialResults.size)
        assertTrue(ex.partialResults[0].passed)
        assertFalse(ex.partialResults[1].passed)
    }

    @Test
    fun `text assertion mismatch fails the step`() {
        val driver = FakeUiDriver()
        driver.element("list").currentText = "Backpack"
        val ex = assertThrows<StepExecutionException> {
            executor(driver).execute(
                plan(
                    PlanStep("s1", "check title", Action.ASSERT, assertion = Assertion(AssertionKind.TEXT_EQUALS, "products.list", expected = "Sauce Labs")),
                ),
            )
        }
        assertEquals("s1", ex.stepId)
    }

    @Test
    fun `wait for view passes when an anchor element resolves`() {
        val driver = FakeUiDriver()
        val results = executor(driver).execute(
            plan(PlanStep("s1", "wait products", Action.WAIT_FOR_VIEW, expectedViewAfter = "products")),
        )
        assertTrue(results.single().passed)
    }
}
