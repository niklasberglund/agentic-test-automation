package com.agentictest.test

import com.agentictest.test.md.MarkdownParseException
import com.agentictest.test.md.MarkdownTestParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class MarkdownTestParserTest {

    private val valid = """
        ---
        tags: [smoke, auth]
        ---
        # User can log in with valid credentials

        1. enter username "standard_user" into the login form
        2. enter password "secret_sauce"
        3. tap the login button

        ## Verify
        - the products list screen is shown
    """.trimIndent()

    @Test
    fun `parses title, steps, verifications and tags`() {
        val parsed = MarkdownTestParser.parse(valid, "login.test.md")
        assertEquals("User can log in with valid credentials", parsed.name)
        assertEquals("user-can-log-in-with-valid-credentials", parsed.testKey)
        assertEquals(3, parsed.steps.size)
        assertEquals(1, parsed.verifySteps.size)
        assertEquals(listOf("smoke", "auth"), parsed.tags)
        assertTrue(parsed.steps[0].contains("standard_user"))
        // verifications are marked for the planner
        assertTrue(parsed.nlSteps().last().startsWith("Verify that"))
    }

    @Test
    fun `works without front matter`() {
        val md = """
            # Simple test

            - do a thing
        """.trimIndent()
        val parsed = MarkdownTestParser.parse(md, "simple.test.md")
        assertEquals("Simple test", parsed.name)
        assertEquals(1, parsed.steps.size)
        assertTrue(parsed.tags.isEmpty())
    }

    @Test
    fun `missing H1 fails loudly`() {
        val md = "- a step without a title"
        assertThrows<MarkdownParseException> { MarkdownTestParser.parse(md, "bad.test.md") }
    }

    @Test
    fun `no steps fails loudly`() {
        val md = "# A title with no steps"
        assertThrows<MarkdownParseException> { MarkdownTestParser.parse(md, "empty.test.md") }
    }

    @Test
    fun `app and appVersion front matter keys are rejected in M1`() {
        val md = """
            ---
            appVersion: 1.4.0
            ---
            # Has a version

            - a step
        """.trimIndent()
        assertThrows<MarkdownParseException> { MarkdownTestParser.parse(md, "versioned.test.md") }
    }
}
