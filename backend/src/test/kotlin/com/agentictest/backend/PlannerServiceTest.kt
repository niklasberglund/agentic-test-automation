package com.agentictest.backend

import com.agentictest.backend.planner.UngroundableStepException
import com.agentictest.model.Action
import com.agentictest.model.CreateLocatorRequest
import com.agentictest.model.ElementKind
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

    @Test
    fun `heal supersedes the active plan and bumps generation`() {
        val rig = TestRig()
        val (appName, versionLabel) = seed(rig)
        rig.fakeClaude.enqueue(validSteps())
        val first = rig.planner.resolve(request(appName, versionLabel))

        rig.fakeClaude.enqueue(validSteps())
        val healed = rig.planner.heal(first.planId, "element not found at runtime")

        val plans = rig.planner.listPlans("user-can-log-in").sortedBy { it.generation }
        assertEquals(2, plans.size)
        assertEquals(PlanStatus.INVALIDATED, plans[0].status)
        assertEquals(1, plans[0].generation)
        assertEquals(PlanStatus.ACTIVE, plans[1].status)
        assertEquals(2, plans[1].generation)
        assertEquals(healed.planId, plans[1].id)
    }
}
