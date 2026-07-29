package com.agentictest.backend

import com.agentictest.backend.planner.PlanStaleException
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
        rig.fakeClaude.enqueue(validSteps())

        val first = rig.planner.resolve(request(appName, versionLabel))
        val second = rig.planner.resolve(request(appName, versionLabel))

        assertFalse(first.fromCache)
        assertTrue(second.fromCache)
        assertEquals(1, rig.fakeClaude.callCount, "cache hit must not call the model again")
        assertEquals(first.planId, second.planId)
        // Locators for referenced elements travel alongside the plan.
        assertTrue(second.resolvedElements.any { it.ref == "login.login_button" })
    }

    @Test
    fun `an invalid plan is retried once then rejected as ungroundable`() {
        val rig = TestRig()
        val (appName, versionLabel) = seed(rig)
        val bogus = listOf(PlanStep("s1", "tap ghost", Action.TAP, targetElementRef = "login.does_not_exist"))
        rig.fakeClaude.enqueue(bogus, bogus) // both attempts invalid

        assertThrows<UngroundableStepException> { rig.planner.resolve(request(appName, versionLabel)) }
        assertEquals(2, rig.fakeClaude.callCount, "validation failure must trigger exactly one retry")
    }

    @Test
    fun `validation retry succeeds when the second attempt is valid`() {
        val rig = TestRig()
        val (appName, versionLabel) = seed(rig)
        val bogus = listOf(PlanStep("s1", "tap ghost", Action.TAP, targetElementRef = "login.does_not_exist"))
        rig.fakeClaude.enqueue(bogus, validSteps())

        val result = rig.planner.resolve(request(appName, versionLabel))
        assertFalse(result.fromCache)
        assertEquals(2, rig.fakeClaude.callCount)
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
        rig.fakeClaude.enqueue(validSteps())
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
        assertEquals(1, rig.fakeClaude.callCount, "unrelated curation must not re-plan")
    }

    /**
     * The other half: when an element the plan *does* name changes meaning, the run stops.
     * It is never re-planned automatically — whether the mapping still holds is a tester's call.
     */
    @Test
    fun `a plan goes stale when a referenced element changes meaning`() {
        val rig = TestRig()
        val (appName, versionLabel) = seed(rig)
        rig.fakeClaude.enqueue(validSteps())
        rig.planner.resolve(request(appName, versionLabel))

        val loginButton = rig.repo.listElements(loginViewId(rig, appName, versionLabel)).first { it.slug == "login_button" }
        rig.repo.updateElement(loginButton.id, UpdateElementRequest(description = "signs you up for a new account"))

        val stale = assertThrows<PlanStaleException> { rig.planner.resolve(request(appName, versionLabel)) }
        assertTrue(stale.message!!.contains("stale"))
        assertEquals(1, rig.fakeClaude.callCount, "a stale plan must not silently re-plan")
    }

    /** Ignoring a referenced element is a harder break than editing it, and reads as such. */
    @Test
    fun `ignoring a referenced element names it in the stale message`() {
        val rig = TestRig()
        val (appName, versionLabel) = seed(rig)
        rig.fakeClaude.enqueue(validSteps())
        rig.planner.resolve(request(appName, versionLabel))

        val loginButton = rig.repo.listElements(loginViewId(rig, appName, versionLabel)).first { it.slug == "login_button" }
        rig.repo.updateElement(loginButton.id, UpdateElementRequest(status = ElementStatus.ARCHIVED))

        val stale = assertThrows<PlanStaleException> { rig.planner.resolve(request(appName, versionLabel)) }
        assertTrue(stale.message!!.contains("login.login_button"), "the tester needs to know which element moved")
    }

    /**
     * The escape hatch, and the only way a plan is ever replaced: a human invalidates it,
     * and the next run generates afresh. Generation records that it happened.
     */
    @Test
    fun `invalidating a stale plan lets the next run re-plan`() {
        val rig = TestRig()
        val (appName, versionLabel) = seed(rig)
        rig.fakeClaude.enqueue(validSteps())
        val first = rig.planner.resolve(request(appName, versionLabel))

        val loginButton = rig.repo.listElements(loginViewId(rig, appName, versionLabel)).first { it.slug == "login_button" }
        rig.repo.updateElement(loginButton.id, UpdateElementRequest(description = "signs you in"))
        assertThrows<PlanStaleException> { rig.planner.resolve(request(appName, versionLabel)) }

        rig.planner.invalidatePlan(first.planId)
        rig.fakeClaude.enqueue(validSteps())
        val replanned = rig.planner.resolve(request(appName, versionLabel))

        assertFalse(replanned.fromCache)
        val plans = rig.planner.listPlans("user-can-log-in").sortedBy { it.generation }
        assertEquals(2, plans.size)
        assertEquals(PlanStatus.INVALIDATED, plans[0].status)
        assertEquals(1, plans[0].generation)
        assertEquals(PlanStatus.ACTIVE, plans[1].status)
        assertEquals(2, plans[1].generation)
        assertEquals(replanned.planId, plans[1].id)

        // And the fresh plan is itself stable.
        assertTrue(rig.planner.resolve(request(appName, versionLabel)).fromCache)
    }

    private fun loginViewId(rig: TestRig, appName: String, versionLabel: String): String {
        val version = rig.repo.findVersion(rig.repo.findAppByName(appName)!!.id, versionLabel)!!
        return rig.repo.listViews(version.id).first { it.slug == "login" }.id
    }
}
