package com.agentictest.crawler

import com.agentictest.model.CreateLocatorRequest
import com.agentictest.model.LocatorStrategy
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ElementIdentityTest {

    private fun key(vararg locators: CreateLocatorRequest, occurrences: MutableMap<String, Int> = mutableMapOf()) =
        ElementIdentity.key(locators.toList(), occurrences)

    private val xpath = CreateLocatorRequest(LocatorStrategy.XPATH, "/hierarchy/x[1]", 99)

    @Test
    fun `identity is the best non-xpath locator`() {
        val k = key(
            CreateLocatorRequest(LocatorStrategy.ACCESSIBILITY_ID, "sign in", 0),
            CreateLocatorRequest(LocatorStrategy.RESOURCE_ID, "com.app:id/btn", 1),
            xpath,
        )
        assertEquals("ACCESSIBILITY_ID:sign in#0", k)
    }

    /**
     * The refusal that keeps a re-capture from duplicating a list row: an absolute XPath
     * encodes a sibling index that means something different at every scroll offset, so an
     * element with nothing else is not reconcilable and ingest must skip it.
     */
    @Test
    fun `an element with only an xpath has no identity`() {
        assertTrue(key(xpath).isBlank())
    }

    /** Two rows with the same text are told apart by order, not merged into one. */
    @Test
    fun `repeats within one capture are disambiguated by occurrence`() {
        val occurrences = mutableMapOf<String, Int>()
        val addToCart = CreateLocatorRequest(LocatorStrategy.UIAUTOMATOR, """new UiSelector().text("Add")""", 0)

        val first = key(addToCart, xpath, occurrences = occurrences)
        val second = key(addToCart, xpath, occurrences = occurrences)

        assertNotEquals(first, second)
        assertTrue(first.endsWith("#0") && second.endsWith("#1"))
    }

    /**
     * The reason the key is a locator rather than a hash of every attribute: a screen with
     * a clock or a cart badge would otherwise mint a new identity — and a duplicate row —
     * on every single capture.
     */
    @Test
    fun `changing text does not change the identity of an element with a resource id`() {
        val stable = CreateLocatorRequest(LocatorStrategy.RESOURCE_ID, "com.app:id/cart_count", 0)
        val before = key(stable, CreateLocatorRequest(LocatorStrategy.UIAUTOMATOR, """new UiSelector().text("2")""", 1), xpath)
        val after = key(stable, CreateLocatorRequest(LocatorStrategy.UIAUTOMATOR, """new UiSelector().text("3")""", 1), xpath)

        assertEquals(before, after)
    }

    /** Two captures of the same screen must agree element for element. */
    @Test
    fun `a screen captured twice yields the same keys`() {
        val xml = requireNotNull(javaClass.classLoader.getResourceAsStream("login-screen.xml"))
            .readBytes().decodeToString()

        val first = ScreenCapture.buildManifest(xml, "login").elements.map { it.identityKey }
        val second = ScreenCapture.buildManifest(xml, "login").elements.map { it.identityKey }

        assertEquals(first, second)
        assertTrue(first.any { it.isNotBlank() }, "the fixture must produce at least one reconcilable element")
    }
}
