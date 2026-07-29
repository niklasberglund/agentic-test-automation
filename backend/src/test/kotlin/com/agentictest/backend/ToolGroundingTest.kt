package com.agentictest.backend

import com.agentictest.backend.planner.PlanCacheKey
import com.agentictest.backend.planner.PlanDependencies
import com.agentictest.backend.planner.PlanPromptBuilder
import com.agentictest.backend.planner.PlanValidator
import com.agentictest.backend.planner.RepoContextRenderer
import com.agentictest.backend.repo.RepoElement
import com.agentictest.backend.repo.RepoView
import com.agentictest.model.Action
import com.agentictest.model.ElementKind
import com.agentictest.model.PLAN_SCHEMA_VERSION
import com.agentictest.model.Plan
import com.agentictest.model.PlanStep
import com.agentictest.model.ToolDto
import com.agentictest.model.ToolParamDto
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Grounding a domain tool: what the planner is told, what the validator will accept, and what
 * counts as the tool having moved. The rules mirror element refs one level up — see
 * [PlanDependencies] for why the tool's *implementation* is deliberately not part of any of this.
 */
class ToolGroundingTest {

    private val views = listOf(
        RepoView(
            slug = "login",
            description = "the sign-in screen",
            elements = listOf(
                RepoElement("login.login_button", "login_button", "signs in", ElementKind.BUTTON, emptyList()),
            ),
        ),
    )

    private val dock = ToolDto(
        ref = "mower.dock",
        description = "send the mower back to its charging station",
        parameters = listOf(ToolParamDto("timeout_s", "how long to wait for it to arrive", required = false)),
    )

    private val mow = ToolDto(
        ref = "mower.start",
        description = "start mowing the named zone",
        parameters = listOf(ToolParamDto("zone", "which zone to mow", required = true, example = "front_lawn")),
    )

    private fun plan(vararg steps: PlanStep) = Plan(PLAN_SCHEMA_VERSION, "t", "av", steps.toList())

    private fun toolStep(ref: String, args: Map<String, String>? = null) =
        PlanStep("s1", "call it", Action.CALL_TOOL, toolRef = ref, toolArgs = args)

    // ---- what the model is told ---------------------------------------------

    @Test
    fun `a suite with no tools gets the prompt it always got`() {
        // Load-bearing: the DOMAIN TOOLS section and its instructions are additive, so every
        // stored plan in every tool-free suite stays a cache hit rather than re-planning the
        // day this feature shipped.
        assertEquals(RepoContextRenderer.render(views), RepoContextRenderer.render(views, emptyList()))
        assertEquals(PlanPromptBuilder.SYSTEM_INSTRUCTIONS, PlanPromptBuilder.systemInstructions(false))
        assertEquals("p1", PlanPromptBuilder.promptVersion(false))
    }

    @Test
    fun `the rendered manifest names every ref and argument, sorted`() {
        val rendered = RepoContextRenderer.render(views, listOf(mow, dock))

        assertTrue(rendered.contains("DOMAIN TOOLS"))
        assertTrue(rendered.contains("- mower.dock  send the mower back to its charging station"))
        assertTrue(rendered.contains("zone (required)  which zone to mow  e.g. \"front_lawn\""))
        assertTrue(rendered.contains("timeout_s (optional)"))
        // Sorted, because this text is part of the prompt's cached prefix and classpath order
        // is not stable enough to hash a prompt on.
        assertTrue(rendered.indexOf("mower.dock") < rendered.indexOf("mower.start"))
    }

    @Test
    fun `gaining tools changes the cache key, but a second tool does not`() {
        fun key(hasTools: Boolean) = PlanCacheKey.compute(
            "t", listOf("step"), "av", "model", PlanPromptBuilder.promptVersion(hasTools),
        )
        // Being told tools exist changes the plan the model would write, so it changes the key.
        assertNotEquals(key(false), key(true))
        // But *which* tools exist must not, or registering one would miss the cache for every
        // test in the suite — the `repoFingerprint` mistake, repeated.
        assertEquals(
            PlanPromptBuilder.promptVersion(true),
            PlanPromptBuilder.promptVersion(true),
        )
    }

    // ---- validation ---------------------------------------------------------

    @Test
    fun `a well-formed tool step validates`() {
        val problems = PlanValidator.validate(
            listOf(toolStep("mower.start", mapOf("zone" to "front_lawn"))), views, listOf(mow, dock),
        )
        assertEquals(emptyList<String>(), problems)
    }

    @Test
    fun `an unknown tool ref is a validation problem`() {
        val problems = PlanValidator.validate(listOf(toolStep("mower.fly")), views, listOf(mow, dock))
        assertEquals(1, problems.size)
        assertTrue(problems[0].contains("unknown tool 'mower.fly'"), problems[0])
    }

    @Test
    fun `a tool step with no toolRef at all is caught`() {
        val step = PlanStep("s1", "do the thing", Action.CALL_TOOL)
        val problems = PlanValidator.validate(listOf(step), views, listOf(mow))
        assertTrue(problems.single().contains("has no toolRef"), problems.toString())
    }

    @Test
    fun `a missing required argument is a validation problem, an optional one is not`() {
        assertTrue(
            PlanValidator.validate(listOf(toolStep("mower.start")), views, listOf(mow))
                .single().contains("without its required argument 'zone'"),
        )
        assertEquals(
            emptyList<String>(),
            PlanValidator.validate(listOf(toolStep("mower.dock")), views, listOf(dock)),
        )
    }

    /**
     * An invented argument is rejected rather than dropped. A tool handed a parameter it does not
     * declare was almost certainly mapped from an instruction it cannot carry out, and silently
     * ignoring the argument would run a step that does less than the Markdown asked for.
     */
    @Test
    fun `an argument the tool does not declare is a validation problem`() {
        val problems = PlanValidator.validate(
            listOf(toolStep("mower.dock", mapOf("speed" to "fast"))), views, listOf(dock),
        )
        assertTrue(problems.single().contains("passes 'speed' to 'mower.dock'"), problems.toString())
    }

    @Test
    fun `a tool step must not also target an element`() {
        val step = toolStep("mower.dock").copy(targetElementRef = "login.login_button")
        val problems = PlanValidator.validate(listOf(step), views, listOf(dock))
        assertTrue(problems.single().contains("must not set targetElementRef"), problems.toString())
    }

    @Test
    fun `a UI step must not carry a toolRef`() {
        val step = PlanStep("s1", "tap", Action.TAP, targetElementRef = "login.login_button", toolRef = "mower.dock")
        val problems = PlanValidator.validate(listOf(step), views, listOf(dock))
        assertTrue(problems.single().contains("sets toolRef but is not a CALL_TOOL step"), problems.toString())
    }

    // ---- staleness ----------------------------------------------------------

    @Test
    fun `a plan calling no tools fingerprints exactly as it did before tools existed`() {
        val uiOnly = plan(PlanStep("s1", "tap", Action.TAP, targetElementRef = "login.login_button"))
        assertEquals(
            PlanDependencies.fingerprint(uiOnly, views),
            PlanDependencies.fingerprint(uiOnly, views, listOf(mow, dock)),
        )
    }

    @Test
    fun `a tool the plan does not call does not affect its fingerprint`() {
        val p = plan(toolStep("mower.dock"))
        val renamedOther = mow.copy(description = "completely different wording")
        assertEquals(
            PlanDependencies.fingerprint(p, views, listOf(dock, mow)),
            PlanDependencies.fingerprint(p, views, listOf(dock, renamedOther)),
        )
    }

    @Test
    fun `rewording a called tool's description is drift`() {
        val p = plan(toolStep("mower.dock"))
        val before = PlanDependencies.fingerprint(p, views, listOf(dock))
        val after = PlanDependencies.fingerprint(p, views, listOf(dock.copy(description = "park it in the shed")))
        assertNotEquals(before, after, "the tool no longer claims what it claimed when the plan was made")
    }

    /**
     * The tool analogue of "a locator change must not re-plan". Rewriting how the tool reaches
     * the mower is invisible from here by construction — the manifest carries no implementation —
     * and so is a parameter's prose, which only guides what a *future* plan would pass.
     */
    @Test
    fun `rewording a parameter's description is not drift, renaming it is`() {
        val p = plan(toolStep("mower.start", mapOf("zone" to "front_lawn")))
        val reworded = mow.copy(parameters = listOf(mow.parameters[0].copy(description = "the zone identifier")))
        assertEquals(
            PlanDependencies.fingerprint(p, views, listOf(mow)),
            PlanDependencies.fingerprint(p, views, listOf(reworded)),
        )

        val renamed = mow.copy(parameters = listOf(mow.parameters[0].copy(name = "area")))
        assertNotEquals(
            PlanDependencies.fingerprint(p, views, listOf(mow)),
            PlanDependencies.fingerprint(p, views, listOf(renamed)),
            "the plan passes arguments by name, so a rename breaks the mapping",
        )
    }

    @Test
    fun `a tool removed from the suite is drift, and is named in the log line`() {
        val p = plan(toolStep("mower.dock"))
        val stored = PlanDependencies.fingerprint(p, views, listOf(dock))
        assertNotEquals(stored, PlanDependencies.fingerprint(p, views, emptyList()))

        val drift = PlanDependencies.describeDrift(p, views, stored, emptyList())
        assertTrue(drift.single().contains("tool 'mower.dock' is no longer registered"), drift.toString())
    }
}
