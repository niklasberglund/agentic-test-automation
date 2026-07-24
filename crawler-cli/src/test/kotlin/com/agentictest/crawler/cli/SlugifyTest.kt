package com.agentictest.crawler.cli

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SlugifyTest {
    @Test
    fun `slugify normalizes to snake case`() {
        assertEquals("login_screen", slugify("Login Screen"))
        assertEquals("products", slugify("  Products!  "))
        assertEquals("view_1", slugify("View #1"))
        assertEquals("screen", slugify("   "))
    }
}
