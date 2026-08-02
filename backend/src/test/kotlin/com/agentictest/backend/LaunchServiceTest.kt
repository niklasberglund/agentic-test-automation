package com.agentictest.backend

import com.agentictest.backend.run.ConflictException
import com.agentictest.backend.run.LaunchService
import com.agentictest.model.Action
import com.agentictest.model.CreateLocatorRequest
import com.agentictest.model.ElementKind
import com.agentictest.model.LaunchState
import com.agentictest.model.LocatorStrategy
import com.agentictest.model.PlanStep
import com.agentictest.model.ReportRunRequest
import com.agentictest.model.ResolveRequest
import com.agentictest.model.RunStatus
import com.agentictest.model.SnapshotElement
import com.agentictest.model.SnapshotManifest
import com.agentictest.model.StartLaunchRequest
import com.agentictest.model.StepResultReport
import com.agentictest.model.UpdateElementRequest
import com.agentictest.model.UpdateViewRequest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** Launches: numbering, the runs that attach to one, and the outcomes a launch can end with. */
class LaunchServiceTest {

    /** No device session is open. The route supplies the real answer; here it is always "free". */
    private val deviceFree: () -> String? = { null }

    private fun seedVersion(rig: TestRig, label: String = "1.0"): String {
        val app = rig.repo.findAppByName("demo") ?: rig.repo.createApp("demo", "android")
        val version = rig.repo.createVersion(app.id, label)
        val snap = rig.repo.ingestSnapshot(
            version.id,
            SnapshotManifest(
                fingerprint = "fp-$label",
                suggestedSlug = "screen",
                elements = listOf(
                    SnapshotElement(
                        "login", ElementKind.BUTTON, null,
                        listOf(CreateLocatorRequest(LocatorStrategy.RESOURCE_ID, "btn", 0)),
                    ),
                ),
            ),
            null, null,
        )
        rig.repo.updateView(snap.viewId, UpdateViewRequest(slug = "login"))
        rig.repo.listElements(snap.viewId)
            .forEach { rig.repo.updateElement(it.id, UpdateElementRequest(slug = "login_button")) }
        return version.id
    }

    private fun reportRun(rig: TestRig, versionLabel: String, status: RunStatus, launchId: String?) {
        rig.fakePlanner.enqueue(listOf(PlanStep("s1", "tap login", Action.TAP, targetElementRef = "login.login_button")))
        val plan = rig.planner.resolve(
            ResolveRequest(
                testKey = "t-${System.nanoTime()}",
                nlName = "test ${System.nanoTime()}",
                nlSteps = listOf("tap the login button"),
                appName = "demo",
                appVersionLabel = versionLabel,
            ),
        )
        rig.planner.reportRun(
            ReportRunRequest(
                plan.planId,
                status,
                listOf(StepResultReport("s1", passed = status == RunStatus.PASSED)),
                launchId,
            ),
        )
    }

    /**
     * A started suite is still the live one until its process exits, and starting a second is a
     * conflict by design — so a test that starts several has to wait, exactly as an operator does.
     */
    private fun awaitExit(launches: LaunchService, id: String) {
        val deadline = System.currentTimeMillis() + 20_000
        while (launches.get(id).state == LaunchState.RUNNING) {
            assertTrue(System.currentTimeMillis() < deadline, "launch $id never exited")
            Thread.sleep(20)
        }
    }

    @Test
    fun `launches are numbered per app version, not globally`() {
        val rig = TestRig()
        val one = seedVersion(rig, "1.0")
        val two = seedVersion(rig, "2.0")
        val launches = rig.launches()

        fun startAndFinish(versionId: String): Int {
            val launch = launches.start(StartLaunchRequest(versionId), deviceFree)
            awaitExit(launches, launch.id)
            return launch.sequence
        }

        assertEquals(1, startAndFinish(one))
        assertEquals(2, startAndFinish(one))
        // A second version starts its own count: "#1" is a number the operator reads next to a
        // version, and continuing from another version's total would make it meaningless.
        assertEquals(1, startAndFinish(two))
    }

    @Test
    fun `a launch counts only its own runs, and never the ad-hoc ones`() {
        val rig = TestRig()
        val versionId = seedVersion(rig)
        val launch = rig.launches().start(StartLaunchRequest(versionId), deviceFree)

        reportRun(rig, "1.0", RunStatus.PASSED, launch.id)
        reportRun(rig, "1.0", RunStatus.FAILED, launch.id)
        // Somebody running the suite from a terminal at the same time. Permanently unattached.
        reportRun(rig, "1.0", RunStatus.PASSED, launchId = null)

        val detail = rig.launches().detail(launch.id)
        assertEquals(2, detail.runs.size)
        assertEquals(1, detail.launch.passed)
        assertEquals(1, detail.launch.failed)
        assertTrue(detail.runs.all { it.launchId == launch.id })
    }

    @Test
    fun `a run reported without a launch stays ad-hoc and reads exactly as before`() {
        val rig = TestRig()
        seedVersion(rig)
        reportRun(rig, "1.0", RunStatus.PASSED, launchId = null)

        val run = rig.planner.listRuns().single()
        assertNull(run.launchId)
        // The unfiltered listing is what every other page derives from, so it must still see it.
        assertEquals(1, rig.planner.listRuns().size)
    }

    @Test
    fun `a launch whose suite died partway still reports the runs it produced`() {
        val rig = TestRig()
        val versionId = seedVersion(rig)
        // Exits non-zero after reporting nothing itself; the two runs below stand in for the
        // tests that did complete before it fell over.
        val launches = rig.launches("exit 1")
        val launch = launches.start(StartLaunchRequest(versionId), deviceFree)
        reportRun(rig, "1.0", RunStatus.PASSED, launch.id)
        reportRun(rig, "1.0", RunStatus.FAILED, launch.id)

        awaitExit(launches, launch.id)
        val summary = launches.get(launch.id)
        // The process failed and the runs still stand. The verdict is counted from them, so
        // there is nothing to wait for and nothing that can disagree with them.
        assertEquals(LaunchState.EXITED, summary.state)
        assertEquals(1, summary.exitCode)
        assertEquals(1, summary.passed)
        assertEquals(1, summary.failed)
    }

    @Test
    fun `a suite cannot start while a capture session holds the device`() {
        val rig = TestRig()
        val versionId = seedVersion(rig)
        val failure = assertThrows<ConflictException> {
            rig.launches().start(StartLaunchRequest(versionId)) { "session_7" }
        }
        assertTrue(failure.message!!.contains("session_7"), "the message should name the session")
        // Nothing was spawned, so nothing was recorded — a refused start is not a launch.
        assertTrue(rig.launches().list(versionId).isEmpty())
    }

    @Test
    fun `a launch left running by a dead backend is closed rather than left permanently live`() {
        val rig = TestRig()
        val versionId = seedVersion(rig)
        val launches = rig.launches("sleep 20")
        val launch = launches.start(StartLaunchRequest(versionId), deviceFree)
        assertEquals(LaunchState.RUNNING, launches.get(launch.id).state)

        // Stands in for a restart: the process that would have noticed the exit is gone.
        launches.closeOrphans()

        // UNKNOWN, not FAILED_TO_START: it ran, and may well have reported runs before the
        // backend went down. What is missing is only how the process ended.
        val closed = launches.get(launch.id)
        assertEquals(LaunchState.UNKNOWN, closed.state)
        assertTrue(closed.failure!!.contains("backend"))
    }
}
