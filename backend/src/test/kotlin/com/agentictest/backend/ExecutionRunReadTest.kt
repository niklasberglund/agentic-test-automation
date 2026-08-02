package com.agentictest.backend

import com.agentictest.backend.repo.NotFoundException
import com.agentictest.model.Action
import com.agentictest.model.Assertion
import com.agentictest.model.AssertionKind
import com.agentictest.model.CreateLocatorRequest
import com.agentictest.model.ElementKind
import com.agentictest.model.LocatorStrategy
import com.agentictest.model.PlanStep
import com.agentictest.model.ReportRunRequest
import com.agentictest.model.ResolveRequest
import com.agentictest.model.RunStatus
import com.agentictest.model.SnapshotElement
import com.agentictest.model.SnapshotManifest
import com.agentictest.model.StepResultReport
import com.agentictest.model.UpdateElementRequest
import com.agentictest.model.UpdateViewRequest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** Read side of `execution_runs` — what the runs list and run detail pages are served from. */
class ExecutionRunReadTest {

    private fun seed(rig: TestRig): Pair<String, String> {
        val app = rig.repo.createApp("demo", "android")
        val version = rig.repo.createVersion(app.id, "1.0")
        val snap = rig.repo.ingestSnapshot(
            version.id,
            SnapshotManifest(
                fingerprint = "fp-login",
                suggestedSlug = "screen",
                elements = listOf(
                    SnapshotElement("username", ElementKind.INPUT, null, listOf(CreateLocatorRequest(LocatorStrategy.RESOURCE_ID, "user", 0))),
                    SnapshotElement("login", ElementKind.BUTTON, null, listOf(CreateLocatorRequest(LocatorStrategy.RESOURCE_ID, "btn", 0))),
                ),
            ),
            null, null,
        )
        rig.repo.updateView(snap.viewId, UpdateViewRequest(slug = "login"))
        rig.repo.listElements(snap.viewId).forEach { el ->
            val slug = if (el.kind == ElementKind.INPUT) "username_field" else "login_button"
            rig.repo.updateElement(el.id, UpdateElementRequest(slug = slug))
        }
        return app.name to version.label
    }

    /** Three steps, so a run can stop partway and the untried tail is observable. */
    private fun threeSteps() = listOf(
        PlanStep("s1", "type username", Action.TYPE_TEXT, targetElementRef = "login.username_field", inputData = "alice"),
        PlanStep("s2", "tap login", Action.TAP, targetElementRef = "login.login_button"),
        PlanStep("s3", "check we landed", Action.TAP, targetElementRef = "login.login_button"),
    )

    private fun planFor(rig: TestRig): String {
        val (appName, versionLabel) = seed(rig)
        rig.fakePlanner.enqueue(threeSteps())
        return rig.planner.resolve(
            ResolveRequest(
                testKey = "user-can-log-in",
                nlName = "user can log in",
                nlSteps = listOf("enter username alice", "tap the login button", "check we landed"),
                appName = appName,
                appVersionLabel = versionLabel,
            ),
        ).planId
    }

    @Test
    fun `a passed run reports every step and joins the plan's own text`() {
        val rig = TestRig()
        val planId = planFor(rig)
        rig.planner.reportRun(
            ReportRunRequest(
                planId, RunStatus.PASSED,
                threeSteps().map { StepResultReport(it.id, usedLocatorId = null, passed = true) },
            ),
        )

        val summary = rig.planner.listRuns().single()
        assertEquals(RunStatus.PASSED, summary.status)
        assertEquals("user-can-log-in", summary.testKey)
        assertEquals(3, summary.stepCount)
        assertNull(summary.failedStepId)

        val detail = rig.planner.getRun(summary.id)
        assertEquals(3, detail.steps.size)
        assertTrue(detail.steps.all { it.passed })
        // The description and action come from the stored plan, not from the run report.
        assertEquals("type username", detail.steps[0].description)
        assertEquals(Action.TYPE_TEXT, detail.steps[0].action)
        assertEquals("alice", detail.steps[0].inputData)
        assertEquals("fake-model", detail.model)
        assertEquals(1, detail.generation)
    }

    /**
     * The distinction the storyboard rests on: a step the executor never reached is absent,
     * not reported as skipped or as a pass. `stepCount` still counts the whole plan, which is
     * what makes "2 of 3 attempted" sayable.
     */
    @Test
    fun `a failed run carries only the steps that were attempted`() {
        val rig = TestRig()
        val planId = planFor(rig)
        rig.planner.reportRun(
            ReportRunRequest(
                planId, RunStatus.FAILED,
                listOf(
                    StepResultReport("s1", usedLocatorId = null, passed = true),
                    StepResultReport("s2", usedLocatorId = null, passed = false, message = "could not locate 'login.login_button'"),
                ),
            ),
        )

        val summary = rig.planner.listRuns().single()
        assertEquals(RunStatus.FAILED, summary.status)
        assertEquals("s2", summary.failedStepId)
        assertEquals(3, summary.stepCount, "stepCount is the plan's length, not the attempt's")

        val detail = rig.planner.getRun(summary.id)
        assertEquals(listOf("s1", "s2"), detail.steps.map { it.stepId })
        assertFalse(detail.steps[1].passed)
        assertEquals("could not locate 'login.login_button'", detail.steps[1].message)
    }

    /**
     * An ASSERT step's ref lives on the assertion, not the step. The storyboard picks the
     * screenshot from `targetElementRef`, so without the fallback every assert frame — the
     * step that usually matters most in a failed run — draws blank.
     */
    @Test
    fun `an assert step exposes the ref from its assertion`() {
        val rig = TestRig()
        val (appName, versionLabel) = seed(rig)
        val steps = listOf(
            PlanStep(
                "s1", "the login button is visible", Action.ASSERT,
                assertion = Assertion(AssertionKind.VISIBLE, targetElementRef = "login.login_button"),
            ),
        )
        rig.fakePlanner.enqueue(steps)
        val planId = rig.planner.resolve(
            ResolveRequest("assert-test", "assert test", listOf("the login button is visible"), appName, versionLabel),
        ).planId
        rig.planner.reportRun(ReportRunRequest(planId, RunStatus.PASSED, listOf(StepResultReport("s1", null, true))))

        val detail = rig.planner.getRun(rig.planner.listRuns().single().id)
        assertEquals("login.login_button", detail.steps.single().targetElementRef)
    }

    @Test
    fun `runs are listed newest first`() {
        val rig = TestRig()
        val planId = planFor(rig)
        repeat(3) {
            rig.planner.reportRun(
                ReportRunRequest(planId, RunStatus.PASSED, listOf(StepResultReport("s1", null, true))),
            )
            Thread.sleep(2) // createdAt is millisecond-resolution
        }

        val runs = rig.planner.listRuns()
        assertEquals(3, runs.size)
        assertEquals(runs.map { it.createdAt }.sortedDescending(), runs.map { it.createdAt })
    }

    @Test
    fun `an unknown run id is a 404, not an empty run`() {
        val rig = TestRig()
        assertThrows<NotFoundException> { rig.planner.getRun("run_nope") }
    }

    @Test
    fun `no runs is an empty list, not a failure`() {
        assertEquals(emptyList<Any>(), TestRig().planner.listRuns())
    }

    /**
     * The ad-hoc path — a suite somebody started themselves. It is permanent, not a state to be
     * migrated away from, so a run that names no launch must keep reading exactly as it always
     * did: present in the unfiltered listing, with a null launch id and nothing else changed.
     */
    @Test
    fun `a run reported without a launch is unchanged by launches existing`() {
        val rig = TestRig()
        val planId = planFor(rig)
        rig.planner.reportRun(
            ReportRunRequest(planId, RunStatus.PASSED, listOf(StepResultReport("s1", null, true))),
        )

        val run = rig.planner.listRuns().single()
        assertNull(run.launchId)
        assertEquals(RunStatus.PASSED, run.status)
        assertEquals(3, run.stepCount)
    }

    @Test
    fun `filtering by launch returns that launch's runs and nothing else`() {
        val rig = TestRig()
        val planId = planFor(rig)
        val step = listOf(StepResultReport("s1", null, true))
        rig.planner.reportRun(ReportRunRequest(planId, RunStatus.PASSED, step, "launch_a"))
        rig.planner.reportRun(ReportRunRequest(planId, RunStatus.PASSED, step, "launch_b"))
        rig.planner.reportRun(ReportRunRequest(planId, RunStatus.PASSED, step))

        assertEquals(3, rig.planner.listRuns().size)
        assertEquals(listOf("launch_a"), rig.planner.listRuns("launch_a").map { it.launchId })
    }
}
