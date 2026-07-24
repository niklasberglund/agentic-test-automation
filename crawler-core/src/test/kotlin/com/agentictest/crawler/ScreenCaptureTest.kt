package com.agentictest.crawler

import com.agentictest.model.ElementKind
import com.agentictest.model.LocatorStrategy
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ScreenCaptureTest {

    private val loginXml = readFixture("login-screen.xml")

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

    @Test
    fun `password field is treated as an input`() {
        val manifest = ScreenCapture.buildManifest(loginXml, "login")
        val password = manifest.elements.first { it.description.contains("Password") }
        assertEquals(ElementKind.INPUT, password.kind)
    }
}
