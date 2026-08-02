package com.agentictest.backend

import com.agentictest.backend.planner.UngroundableStepException
import com.agentictest.model.Action
import com.agentictest.model.CreateLocatorRequest
import com.agentictest.model.ElementKind
import com.agentictest.model.ElementStatus
import com.agentictest.model.LocatorStrategy
import com.agentictest.model.PlanStatus
import com.agentictest.model.PlanStep
import com.agentictest.model.ResolveRequest
import com.agentictest.model.SnapshotElement
import com.agentictest.model.SnapshotManifest
import com.agentictest.model.UpdateElementRequest
import com.agentictest.model.UpdateViewRequest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class PlannerServiceTest {

    /** Seeds a `login` view with an INPUT `username_field` and a BUTTON `login_button`. */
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

    private fun validSteps() = listOf(
        PlanStep("s1", "type username", Action.TYPE_TEXT, targetElementRef = "login.username_field", inputData = "alice"),
        PlanStep("s2", "tap login", Action.TAP, targetElementRef = "login.login_button"),
    )

    private fun request(appName: String, versionLabel: String) = ResolveRequest(
        testKey = "user-can-log-in",
        nlName = "user can log in",
        nlSteps = listOf("enter username alice", "tap the login button"),
        appName = appName,
        appVersionLabel = versionLabel,
    )

    @Test
    fun `second resolve is a cache hit with zero further LLM calls`() {
        val rig = TestRig()
        val (appName, versionLabel) = seed(rig)
        rig.fakePlanner.enqueue(validSteps())

        val first = rig.planner.resolve(request(appName, versionLabel))
        val second = rig.planner.resolve(request(appName, versionLabel))

        assertFalse(first.fromCache)
        assertTrue(second.fromCache)
        assertEquals(1, rig.fakePlanner.callCount, "cache hit must not call the model again")
        assertEquals(first.planId, second.planId)
        // Locators for referenced elements travel alongside the plan.
        assertTrue(second.resolvedElements.any { it.ref == "login.login_button" })
    }

    @Test
    fun `an invalid plan is retried once then rejected as ungroundable`() {
        val rig = TestRig()
        val (appName, versionLabel) = seed(rig)
        val bogus = listOf(PlanStep("s1", "tap ghost", Action.TAP, targetElementRef = "login.does_not_exist"))
        rig.fakePlanner.enqueue(bogus, bogus) // both attempts invalid

        assertThrows<UngroundableStepException> { rig.planner.resolve(request(appName, versionLabel)) }
        assertEquals(2, rig.fakePlanner.callCount, "validation failure must trigger exactly one retry")
    }

    @Test
    fun `validation retry succeeds when the second attempt is valid`() {
        val rig = TestRig()
        val (appName, versionLabel) = seed(rig)
        val bogus = listOf(PlanStep("s1", "tap ghost", Action.TAP, targetElementRef = "login.does_not_exist"))
        rig.fakePlanner.enqueue(bogus, validSteps())

        val result = rig.planner.resolve(request(appName, versionLabel))
        assertFalse(result.fromCache)
        assertEquals(2, rig.fakePlanner.callCount)
    }

    /**
     * The determinism guarantee. Curation churns `repoFingerprint`, which used to be folded
     * into the cache key — so ignoring one unrelated element silently regenerated every plan
     * on the version and threw away a mapping a human had accepted. Validity now depends only
     * on the elements a plan actually references.
     */
    @Test
    fun `curating an element the plan does not reference leaves the plan untouched`() {
        val rig = TestRig()
        val (appName, versionLabel) = seed(rig)
        rig.fakePlanner.enqueue(validSteps())
        val first = rig.planner.resolve(request(appName, versionLabel))

        // A screen the login plan never mentions, then an element on it ignored.
        val version = rig.repo.findVersion(rig.repo.findAppByName(appName)!!.id, versionLabel)!!
        val other = rig.repo.ingestSnapshot(
            version.id,
            SnapshotManifest(
                fingerprint = "fp-settings",
                suggestedSlug = "settings",
                elements = listOf(
                    SnapshotElement("toggle", ElementKind.BUTTON, null, listOf(CreateLocatorRequest(LocatorStrategy.RESOURCE_ID, "tog", 0))),
                ),
            ),
            null, null,
        )
        val strayFingerprint = rig.repo.repoFingerprint(version.id)
        rig.repo.updateElement(rig.repo.listElements(other.viewId).first().id, UpdateElementRequest(status = ElementStatus.ARCHIVED))
        assertNotEquals(strayFingerprint, rig.repo.repoFingerprint(version.id), "curation must move the repo fingerprint")

        val second = rig.planner.resolve(request(appName, versionLabel))
        assertTrue(second.fromCache)
        assertEquals(first.planId, second.planId)
        assertEquals(1, rig.fakePlanner.callCount, "unrelated curation must not re-plan")
    }

    /**
     * The other half: when an element the plan *does* name changes meaning, the plan is
     * superseded and re-planned. The old row stays as history at its original generation.
     */
    @Test
    fun `a referenced element changing meaning supersedes the plan and re-plans`() {
        val rig = TestRig()
        val (appName, versionLabel) = seed(rig)
        rig.fakePlanner.enqueue(validSteps())
        val first = rig.planner.resolve(request(appName, versionLabel))

        val loginButton = rig.repo.listElements(loginViewId(rig, appName, versionLabel)).first { it.slug == "login_button" }
        rig.repo.updateElement(loginButton.id, UpdateElementRequest(description = "signs you up for a new account"))

        rig.fakePlanner.enqueue(validSteps())
        val replanned = rig.planner.resolve(request(appName, versionLabel))

        assertFalse(replanned.fromCache)
        assertNotEquals(first.planId, replanned.planId)
        assertEquals(2, rig.fakePlanner.callCount)

        val plans = rig.planner.listPlans("user-can-log-in").sortedBy { it.generation }
        assertEquals(2, plans.size)
        assertEquals(PlanStatus.INVALIDATED, plans[0].status)
        assertEquals(1, plans[0].generation)
        assertEquals(PlanStatus.ACTIVE, plans[1].status)
        assertEquals(2, plans[1].generation)

        // The regenerated plan is itself stable — a re-plan happens once, not every run.
        assertTrue(rig.planner.resolve(request(appName, versionLabel)).fromCache)
        assertEquals(2, rig.fakePlanner.callCount)
    }

    /**
     * Ignoring a referenced element is a harder break than editing it: the ref is gone, so
     * the regenerated plan has to ground on something else or fail as ungroundable.
     */
    @Test
    fun `ignoring a referenced element re-plans`() {
        val rig = TestRig()
        val (appName, versionLabel) = seed(rig)
        rig.fakePlanner.enqueue(validSteps())
        val first = rig.planner.resolve(request(appName, versionLabel))

        val loginButton = rig.repo.listElements(loginViewId(rig, appName, versionLabel)).first { it.slug == "login_button" }
        rig.repo.updateElement(loginButton.id, UpdateElementRequest(status = ElementStatus.ARCHIVED))

        // Only the username field survives, so that is all the new plan can target.
        rig.fakePlanner.enqueue(listOf(validSteps().first()))
        val replanned = rig.planner.resolve(request(appName, versionLabel))

        assertFalse(replanned.fromCache)
        assertNotEquals(first.planId, replanned.planId)
        assertTrue(replanned.plan.steps.none { it.targetElementRef == "login.login_button" })
    }

    /**
     * Plans written before dependency tracking existed are backfilled with an empty
     * fingerprint by V2, so they re-plan once and are then stable. Nothing about the
     * repository changed, which is why the log line for this case says so specifically.
     */
    @Test
    fun `a plan predating dependency tracking re-plans once, then is stable`() {
        val rig = TestRig()
        val (appName, versionLabel) = seed(rig)
        rig.fakePlanner.enqueue(validSteps())
        val first = rig.planner.resolve(request(appName, versionLabel))

        // Exactly what the migration leaves behind on an already-stored plan.
        rig.blankDependencyFingerprint(first.planId)

        rig.fakePlanner.enqueue(validSteps())
        assertFalse(rig.planner.resolve(request(appName, versionLabel)).fromCache)
        assertTrue(rig.planner.resolve(request(appName, versionLabel)).fromCache)
        assertEquals(2, rig.fakePlanner.callCount, "the backfilled plan re-plans once, not on every run")
    }

    /** Manual invalidation still forces a fresh plan — the hook a confirmation flow would use. */
    @Test
    fun `invalidating a plan makes the next resolve generate afresh`() {
        val rig = TestRig()
        val (appName, versionLabel) = seed(rig)
        rig.fakePlanner.enqueue(validSteps())
        val first = rig.planner.resolve(request(appName, versionLabel))

        rig.planner.invalidatePlan(first.planId)
        rig.fakePlanner.enqueue(validSteps())
        val replanned = rig.planner.resolve(request(appName, versionLabel))

        assertFalse(replanned.fromCache)
        assertEquals(2, rig.planner.listPlans("user-can-log-in").maxOf { it.generation })
    }

    /**
     * The regression this exists for: a model with nothing to ground onto — a login test pointed
     * at a repository holding no login screen — returns no steps at all. That used to validate
     * clean, store ACTIVE, execute in zero time and report PASSED, so a test that could not be
     * planned was indistinguishable from one that worked.
     */
    @Test
    fun `a plan with no steps is rejected rather than stored as a plan that passes`() {
        val rig = TestRig()
        val (appName, versionLabel) = seed(rig)
        rig.fakePlanner.enqueue(emptyList(), emptyList())

        val failure = assertThrows<UngroundableStepException> { rig.planner.resolve(request(appName, versionLabel)) }

        assertTrue(failure.message!!.contains("no steps"), "the message must say what was wrong: ${failure.message}")
        assertEquals(2, rig.fakePlanner.callCount, "an empty plan gets the same one retry as any other invalid plan")
        assertTrue(
            rig.planner.listPlans("user-can-log-in").none { it.status == PlanStatus.ACTIVE },
            "an ungroundable attempt must never become a runnable plan",
        )
    }

    /** The report reads planning failures from here; without the row they exist only in a log. */
    @Test
    fun `an ungroundable attempt is stored as a FAILED plan carrying the reason`() {
        val rig = TestRig()
        val (appName, versionLabel) = seed(rig)
        val bogus = listOf(PlanStep("s1", "tap ghost", Action.TAP, targetElementRef = "login.does_not_exist"))
        rig.fakePlanner.enqueue(bogus, bogus)

        assertThrows<UngroundableStepException> { rig.planner.resolve(request(appName, versionLabel)) }

        val failed = rig.planner.listPlans(status = PlanStatus.FAILED)
        assertEquals(1, failed.size)
        assertEquals("user-can-log-in", failed.single().testKey)
        assertTrue(failed.single().error!!.contains("login.does_not_exist"), "the reason names the bad ref")
        // What it reached for is kept, not just what was wrong with it.
        assertEquals(listOf("s1"), failed.single().plan.steps.map { it.id })
    }

    /** A failure is a dead end, never a cache entry: the next resolve plans from scratch. */
    @Test
    fun `a recorded failure does not stop the next resolve from succeeding`() {
        val rig = TestRig()
        val (appName, versionLabel) = seed(rig)
        rig.fakePlanner.enqueue(emptyList(), emptyList())
        assertThrows<UngroundableStepException> { rig.planner.resolve(request(appName, versionLabel)) }

        rig.fakePlanner.enqueue(validSteps())
        val recovered = rig.planner.resolve(request(appName, versionLabel))

        assertFalse(recovered.fromCache)
        assertEquals(2, recovered.plan.steps.size)
        assertEquals(1, rig.planner.listPlans(status = PlanStatus.FAILED).size, "the failure is kept as history")
    }

    private fun loginViewId(rig: TestRig, appName: String, versionLabel: String): String {
        val version = rig.repo.findVersion(rig.repo.findAppByName(appName)!!.id, versionLabel)!!
        return rig.repo.listViews(version.id).first { it.slug == "login" }.id
    }
}
