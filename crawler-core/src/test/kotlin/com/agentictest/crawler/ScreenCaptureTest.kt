package com.agentictest.crawler

import com.agentictest.model.ElementKind
import com.agentictest.model.LocatorStrategy
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ScreenCaptureTest {

    private val loginXml = readFixture("login-screen.xml")

    /** The same screen as Appium's uiautomator2 driver actually reports it. */
    private val loginXmlAppium = readFixture("login-screen-appium.xml")

    private fun readFixture(name: String): String =
        requireNotNull(javaClass.classLoader.getResourceAsStream(name)) { "missing fixture $name" }
            .readBytes().decodeToString()

    @Test
    fun `extracts actionable and labeled elements with kinds`() {
        val manifest = ScreenCapture.buildManifest(loginXml, "login")
        val kinds = manifest.elements.map { it.kind }

        // username + password EditTexts, login Button, error TextView, and the scrollable form container.
        assertTrue(manifest.elements.size >= 4, "expected the interesting elements, got ${manifest.elements.size}")
        assertEquals(2, kinds.count { it == ElementKind.INPUT })
        assertTrue(kinds.contains(ElementKind.BUTTON))
        assertTrue(kinds.contains(ElementKind.TEXT))
    }

    @Test
    fun `synthesizes locators in preference order with xpath fallback last`() {
        val manifest = ScreenCapture.buildManifest(loginXml, "login")
        val loginButton = manifest.elements.first { it.kind == ElementKind.BUTTON }
        val strategies = loginButton.locators.map { it.strategy }

        // content-desc present + unique resource-id + text present → accessibility, resource-id, uiautomator, xpath
        assertEquals(LocatorStrategy.ACCESSIBILITY_ID, strategies.first())
        assertTrue(strategies.contains(LocatorStrategy.RESOURCE_ID))
        assertEquals(LocatorStrategy.XPATH, strategies.last())
        assertEquals(99, loginButton.locators.last().priority)
        // priorities are strictly ordered
        assertEquals(loginButton.locators.map { it.priority }, loginButton.locators.map { it.priority }.sorted())
    }

    /**
     * Regression: the parser used to require a literal `<node>` tag, so a real Appium
     * hierarchy produced zero elements and the fingerprint of the empty string — a
     * capture that looked successful and contained nothing.
     */
    @Test
    fun `appium class-named tags parse the same as uiautomator node tags`() {
        val fromDump = ScreenCapture.buildManifest(loginXml, "login")
        val fromAppium = ScreenCapture.buildManifest(loginXmlAppium, "login")

        assertTrue(fromAppium.elements.isNotEmpty(), "appium hierarchy must not parse to nothing")
        assertEquals(fromDump.fingerprint, fromAppium.fingerprint)
        assertEquals(
            fromDump.elements.map { it.description to it.kind },
            fromAppium.elements.map { it.description to it.kind },
        )
        assertEquals(
            fromDump.elements.flatMap { e -> e.locators.map { it.strategy to it.value } },
            fromAppium.elements.flatMap { e -> e.locators.map { it.strategy to it.value } },
        )
    }

    // --- redundant label suppression ---------------------------------------

    private val nestedXml = readFixture("nested-labels.xml")

    private fun descriptions() = ScreenCapture.buildManifest(nestedXml, "orders").elements.map { it.description }

    @Test
    fun `a label inside a labelled clickable ancestor is dropped`() {
        val descriptions = descriptions()

        // The tappable thing survives and is nameable on its own.
        assertTrue(descriptions.contains("ViewGroup: Open settings"), "got: $descriptions")
        // Its inner TextView does not — you cannot tap it, and it says nothing new.
        assertFalse(descriptions.contains("TextView: Settings"), "redundant label kept: $descriptions")
    }

    @Test
    fun `a Button and its inner TextView collapse to one element`() {
        val descriptions = descriptions()

        assertTrue(descriptions.contains("Button: Submit order"), "got: $descriptions")
        assertEquals(0, descriptions.count { it == "TextView: SUBMIT" }, "got: $descriptions")
    }

    @Test
    fun `a label under an unlabelled clickable ancestor is kept`() {
        val descriptions = descriptions()

        // The row carries no label, so the child's text is the only identity there is.
        assertTrue(descriptions.contains("ViewGroup"), "clickable row must survive: $descriptions")
        assertTrue(
            descriptions.contains("TextView: Payment methods"),
            "the only label of an unlabelled row must not be dropped: $descriptions",
        )
    }

    @Test
    fun `free-standing text and actionable descendants are never dropped`() {
        val descriptions = descriptions()

        // No clickable ancestor at all — a legitimate assertion target.
        assertTrue(descriptions.contains("TextView: Your orders"), "got: $descriptions")
        // Actionable, despite sitting under a labelled clickable row.
        assertTrue(descriptions.contains("CheckBox"), "checkable descendant must survive: $descriptions")
        // ...while its sibling label is suppressed.
        assertFalse(descriptions.contains("TextView: Notifications"), "got: $descriptions")
    }

    @Test
    fun `the login fixtures are unaffected by label suppression`() {
        // Regression guard: nothing on this screen is a label nested inside a
        // clickable ancestor, so the extraction must be byte-for-byte what it was.
        val manifest = ScreenCapture.buildManifest(loginXml, "login")

        assertEquals(5, manifest.elements.size)
        assertTrue(manifest.elements.any { it.description == "Button: Login button" })
        assertTrue(manifest.elements.any { it.description == "TextView: Invalid credentials" })
    }

    @Test
    fun `password field is treated as an input`() {
        val manifest = ScreenCapture.buildManifest(loginXml, "login")
        val password = manifest.elements.first { it.description.contains("Password") }
        assertEquals(ElementKind.INPUT, password.kind)
    }
}
