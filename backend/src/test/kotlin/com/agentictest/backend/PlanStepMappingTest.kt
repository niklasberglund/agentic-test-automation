package com.agentictest.backend

import com.agentictest.backend.planner.PlanValidator
import com.agentictest.backend.planner.pojo.AssertionPojo
import com.agentictest.backend.planner.pojo.PlanStepPojo
import com.agentictest.backend.planner.pojo.ToolArgPojo
import com.agentictest.backend.planner.toPlanStep
import com.agentictest.backend.repo.RepoElement
import com.agentictest.backend.repo.RepoView
import com.agentictest.model.Action
import com.agentictest.model.AssertionKind
import com.agentictest.model.ElementKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The POJO the model fills in is not the DSL, and the gap between them is where a whole class of
 * silent failure lives.
 *
 * Strict JSON-schema mode — which OpenRouter needs, and which is what makes the response a typed
 * object rather than prose — makes **every** property required. So a model with nothing to say
 * for an optional field sends `""`, not nothing. Anthropic's structured output omitted them, and
 * that difference broke plans the day the provider changed: it was found against a live model,
 * with a plan whose refs were all correct being rejected as ungroundable.
 */
class PlanStepMappingTest {

    private fun pojo(block: PlanStepPojo.() -> Unit) = PlanStepPojo().apply(block).toPlanStep()

    /**
     * The one that matters. `PlanValidator` rejects a non-CALL_TOOL step whose `toolRef` is
     * non-null — correctly, since a TAP that names a tool is a mis-mapping — so a `toolRef` of
     * `""` on an ordinary step fails every plan in the suite, exhausts the single retry, and is
     * reported as an ungroundable step on a plan that grounds perfectly.
     */
    @Test
    fun `an empty toolRef is absent, not a tool named the empty string`() {
        val step = pojo {
            id = "s1"
            description = "tap login"
            action = Action.TAP
            targetElementRef = "login.login_button"
            toolRef = ""
        }
        assertNull(step.toolRef)

        val repo = listOf(
            RepoView(
                slug = "login",
                description = "",
                elements = listOf(
                    RepoElement(
                        ref = "login.login_button",
                        slug = "login_button",
                        description = "",
                        kind = ElementKind.BUTTON,
                        locators = emptyList(),
                    ),
                ),
            ),
        )
        assertEquals(emptyList<String>(), PlanValidator.validate(listOf(step), repo))
    }

    @Test
    fun `every optional string that arrives blank comes through as absent`() {
        val step = pojo {
            id = "s1"
            description = "press back"
            action = Action.PRESS_BACK
            targetElementRef = ""
            inputData = ""
            expectedViewAfter = ""
            toolRef = ""
        }
        assertNull(step.targetElementRef)
        assertNull(step.inputData)
        assertNull(step.expectedViewAfter)
        assertNull(step.toolRef)
    }

    /**
     * Strict mode fills the nested object in on every step too. An assertion hanging off a TAP is
     * not something any consumer should have to reason about — and `PlanDependencies` reads
     * assertion refs, so a stray one would enlarge the plan's dependency set and re-plan it for
     * a change to an element it never touches.
     */
    @Test
    fun `an assertion on a step that is not an ASSERT is dropped`() {
        val tap = pojo {
            id = "s1"
            action = Action.TAP
            targetElementRef = "login.login_button"
            assertion = AssertionPojo().apply {
                kind = AssertionKind.VISIBLE
                targetElementRef = "login.login_button"
            }
        }
        assertNull(tap.assertion)
    }

    @Test
    fun `an ASSERT keeps its assertion, minus the blanks`() {
        val step = pojo {
            id = "s2"
            action = Action.ASSERT
            assertion = AssertionPojo().apply {
                kind = AssertionKind.VISIBLE
                targetElementRef = "home.greeting"
                expected = ""
            }
        }
        assertEquals(AssertionKind.VISIBLE, step.assertion?.kind)
        assertEquals("home.greeting", step.assertion?.targetElementRef)
        assertNull(step.assertion?.expected)
    }

    /** Real values are untouched — this normalises absence, it does not sanitise content. */
    @Test
    fun `a fully populated tool step survives intact`() {
        val step = pojo {
            id = "s3"
            description = "dock the mower"
            action = Action.CALL_TOOL
            toolRef = "mower.dock"
            toolArgs = listOf(ToolArgPojo().apply { name = "timeout_s"; value = "30" })
        }
        assertEquals("mower.dock", step.toolRef)
        assertEquals(mapOf("timeout_s" to "30"), step.toolArgs)
        assertTrue(step.targetElementRef == null)
    }
}
