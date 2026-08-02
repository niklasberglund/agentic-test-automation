package com.agentictest.backend

import com.agentictest.model.Action
import com.agentictest.model.CreateLocatorRequest
import com.agentictest.model.ElementKind
import com.agentictest.model.LocatorStrategy
import com.agentictest.model.PlanStep
import com.agentictest.model.ResolveRequest
import com.agentictest.model.SnapshotElement
import com.agentictest.model.SnapshotManifest
import com.agentictest.model.ToolDto
import com.agentictest.model.ToolParamDto
import com.agentictest.model.UpdateElementRequest
import com.agentictest.model.UpdateViewRequest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The tool catalog through a real resolve: tools arrive on the request, get grounded from it, and
 * are written down only so the web UI has something to show. Nothing here is ever the authority
 * on what a plan is checked against — see [com.agentictest.backend.planner.ToolCatalog].
 */
class ToolCatalogTest {

    private val dock = ToolDto(
        ref = "mower.dock",
        description = "send the mower back to its charging station",
        parameters = listOf(ToolParamDto("timeout_s", "seconds to wait", required = false)),
    )

    private fun seed(rig: TestRig): Triple<String, String, String> {
        val app = rig.repo.createApp("demo", "android")
        val version = rig.repo.createVersion(app.id, "1.0")
        val snap = rig.repo.ingestSnapshot(
            version.id,
            SnapshotManifest(
                fingerprint = "fp-home",
                suggestedSlug = "screen",
                elements = listOf(
                    SnapshotElement("start", ElementKind.BUTTON, null, listOf(CreateLocatorRequest(LocatorStrategy.RESOURCE_ID, "go", 0))),
                ),
            ),
            null, null,
        )
        rig.repo.updateView(snap.viewId, UpdateViewRequest(slug = "home"))
        rig.repo.updateElement(rig.repo.listElements(snap.viewId).first().id, UpdateElementRequest(slug = "start_button"))
        return Triple(app.name, version.label, version.id)
    }

    private fun request(appName: String, versionLabel: String, tools: List<ToolDto>) = ResolveRequest(
        testKey = "mower-returns-home",
        nlName = "mower returns home",
        nlSteps = listOf("tap start", "send the mower home"),
        appName = appName,
        appVersionLabel = versionLabel,
        tools = tools,
    )

    private fun steps() = listOf(
        PlanStep("s1", "tap start", Action.TAP, targetElementRef = "home.start_button"),
        PlanStep("s2", "send the mower home", Action.CALL_TOOL, toolRef = "mower.dock"),
    )

    @Test
    fun `a resolve records the manifest it was given, with who calls it`() {
        val rig = TestRig()
        val (appName, versionLabel, versionId) = seed(rig)
        rig.fakePlanner.enqueue(steps())

        rig.planner.resolve(request(appName, versionLabel, listOf(dock)))

        val entry = rig.planner.tools.list(versionId).single()
        assertEquals("mower.dock", entry.ref)
        assertEquals(dock.description, entry.description)
        assertEquals(listOf("timeout_s"), entry.parameters.map { it.name })
        assertFalse(entry.parameters.single().required)
        assertEquals(listOf("mower-returns-home"), entry.usedByTests)
    }

    /**
     * A tool that is registered but that no plan has been grounded onto is a normal state, and the
     * catalog has to distinguish it from an unused *view* — hence an empty caller list rather than
     * omitting the row.
     */
    @Test
    fun `a registered tool no plan calls is listed with no callers`() {
        val rig = TestRig()
        val (appName, versionLabel, versionId) = seed(rig)
        val unused = ToolDto("mower.blades", "raise or lower the cutting deck")
        rig.fakePlanner.enqueue(steps())

        rig.planner.resolve(request(appName, versionLabel, listOf(dock, unused)))

        val entries = rig.planner.tools.list(versionId).associateBy { it.ref }
        assertEquals(listOf("mower-returns-home"), entries.getValue("mower.dock").usedByTests)
        assertEquals(emptyList<String>(), entries.getValue("mower.blades").usedByTests)
    }

    /**
     * The point of the catalog being a mirror rather than a registry: a run that no longer offers
     * the tool must not erase the row, because plans that name it are still stored and "this used
     * to be a tool" is what someone reading a broken plan needs to see.
     */
    @Test
    fun `a run without the tool leaves its row in place`() {
        val rig = TestRig()
        val (appName, versionLabel, versionId) = seed(rig)
        rig.fakePlanner.enqueue(steps())
        rig.planner.resolve(request(appName, versionLabel, listOf(dock)))

        // Same suite, tools failed to load — or a subset of tests ran.
        rig.fakePlanner.enqueue(steps())
        runCatching { rig.planner.resolve(request(appName, versionLabel, emptyList())) }

        assertEquals(listOf("mower.dock"), rig.planner.tools.list(versionId).map { it.ref })
    }

    @Test
    fun `an unchanged manifest is a cache hit with no further LLM call`() {
        val rig = TestRig()
        val (appName, versionLabel, _) = seed(rig)
        rig.fakePlanner.enqueue(steps())

        val first = rig.planner.resolve(request(appName, versionLabel, listOf(dock)))
        val second = rig.planner.resolve(request(appName, versionLabel, listOf(dock)))

        assertFalse(first.fromCache)
        assertTrue(second.fromCache)
        assertEquals(1, rig.fakePlanner.callCount)
        assertEquals("mower.dock", second.plan.steps[1].toolRef)
    }

    @Test
    fun `rewording a called tool re-plans, adding an unrelated tool does not`() {
        val rig = TestRig()
        val (appName, versionLabel, _) = seed(rig)
        rig.fakePlanner.enqueue(steps())
        rig.planner.resolve(request(appName, versionLabel, listOf(dock)))

        // A second tool the plan never calls: the manifest changed, the plan did not.
        val other = ToolDto("mower.start", "start mowing")
        assertTrue(rig.planner.resolve(request(appName, versionLabel, listOf(dock, other))).fromCache)
        assertEquals(1, rig.fakePlanner.callCount, "an unrelated tool must not re-plan")

        // Rewording the tool this plan does call is drift.
        rig.fakePlanner.enqueue(steps())
        val replanned = rig.planner.resolve(
            request(appName, versionLabel, listOf(dock.copy(description = "park it in the shed"), other)),
        )
        assertFalse(replanned.fromCache)
        assertEquals(2, rig.fakePlanner.callCount)
    }

    /** A tool step's ref and arguments have to survive into the run read model, or the storyboard draws a blank frame. */
    @Test
    fun `a tool step's ref and args come back on the run`() {
        val rig = TestRig()
        val (appName, versionLabel, _) = seed(rig)
        val withArg = ToolDto("mower.start", "start mowing the named zone", listOf(ToolParamDto("zone", "which zone")))
        rig.fakePlanner.enqueue(
            listOf(
                PlanStep(
                    "s1", "start mowing the front lawn", Action.CALL_TOOL,
                    toolRef = "mower.start", toolArgs = mapOf("zone" to "front_lawn"),
                ),
            ),
        )
        val resolved = rig.planner.resolve(request(appName, versionLabel, listOf(withArg)))

        rig.planner.reportRun(
            com.agentictest.model.ReportRunRequest(
                planId = resolved.planId,
                status = com.agentictest.model.RunStatus.PASSED,
                stepResults = listOf(
                    com.agentictest.model.StepResultReport("s1", passed = true, toolOutput = "mowing front_lawn"),
                ),
            ),
        )

        val step = rig.planner.listRuns().first().let { rig.planner.getRun(it.id) }.steps.single()
        assertEquals("mower.start", step.toolRef)
        assertEquals(mapOf("zone" to "front_lawn"), step.toolArgs)
        assertEquals("mowing front_lawn", step.toolOutput)
    }
}
