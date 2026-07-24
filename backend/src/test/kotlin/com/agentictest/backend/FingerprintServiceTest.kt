package com.agentictest.backend

import com.agentictest.backend.repo.FingerprintService
import com.agentictest.backend.repo.RepoElement
import com.agentictest.backend.repo.RepoView
import com.agentictest.model.ElementKind
import com.agentictest.model.LocatorDto
import com.agentictest.model.LocatorStrategy
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

class FingerprintServiceTest {

    private fun loc(v: String) = LocatorDto("id", LocatorStrategy.RESOURCE_ID, v, 0)

    private val login = RepoView(
        slug = "login",
        description = "the login screen",
        elements = listOf(
            RepoElement("login.username", "username", "username field", ElementKind.INPUT, listOf(loc("user"))),
            RepoElement("login.button", "button", "login button", ElementKind.BUTTON, listOf(loc("btn"))),
        ),
    )
    private val products = RepoView("products", "product list", emptyList())

    @Test
    fun `fingerprint is invariant to view and element ordering`() {
        val a = FingerprintService.fingerprint(listOf(login, products))
        val reorderedViews = FingerprintService.fingerprint(listOf(products, login))
        val reorderedElements = FingerprintService.fingerprint(
            listOf(login.copy(elements = login.elements.reversed()), products),
        )
        assertEquals(a, reorderedViews)
        assertEquals(a, reorderedElements)
    }

    @Test
    fun `fingerprint changes when curated content changes`() {
        val base = FingerprintService.fingerprint(listOf(login))
        val editedDescription = FingerprintService.fingerprint(
            listOf(login.copy(elements = listOf(login.elements[0].copy(description = "the user name box"), login.elements[1]))),
        )
        val editedKind = FingerprintService.fingerprint(
            listOf(login.copy(elements = listOf(login.elements[0].copy(kind = ElementKind.TEXT), login.elements[1]))),
        )
        assertNotEquals(base, editedDescription)
        assertNotEquals(base, editedKind)
    }
}
