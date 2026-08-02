package com.agentictest.backend

import com.agentictest.backend.llm.explainProviderError
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Unwrapping what a provider actually said.
 *
 * The bodies here are real, captured off OpenRouter. That matters: the shape is three layers deep
 * and only the innermost layer means anything, so a synthetic fixture would test the parser
 * against the structure the parser already assumes.
 */
class ProviderErrorTest {

    /**
     * The failure this was written for. `400: Provider returned error` — the SDK's whole message —
     * cost an afternoon; the sentence one layer down is the entire diagnosis and names both the
     * provider and the reason.
     */
    @Test
    fun `the upstream provider's own sentence survives both layers of wrapping`() {
        val body = """
            {"error":{"message":"Provider returned error","code":400,
             "metadata":{"raw":"{\"type\":\"error\",\"error\":{\"type\":\"invalid_request_error\",
             \"message\":\"structured_outputs not supported in your workspace.\"}}",
             "provider_name":"Azure","is_byok":false}}}
        """.trimIndent().replace("\n", "")

        val explained = explainProviderError(body, "400: Provider returned error")

        assertTrue(explained.contains("structured_outputs not supported"), explained)
        assertTrue(explained.contains("Azure"), "the provider that refused it is half the answer")
    }

    @Test
    fun `a plain OpenRouter error with no upstream body still reads as itself`() {
        val body = """{"error":{"message":"No endpoints found for anthropic/claude-opus-5.","code":404}}"""
        assertEquals("No endpoints found for anthropic/claude-opus-5.", explainProviderError(body, "404"))
    }

    /**
     * The rule the whole helper is built around: explaining a failure must never fail. Every
     * unrecognised shape falls back to something, because replacing the real error with a parse
     * error is the one outcome worse than the terse message this replaces.
     */
    @Test
    fun `an unparseable body falls back rather than throwing`() {
        assertTrue(explainProviderError("<html>502 Bad Gateway</html>", "502").contains("502 Bad Gateway"))
        assertEquals("500: something", explainProviderError("", "500: something"))
        assertEquals("no detail", explainProviderError("", null))
        // Valid JSON, but not the shape we know.
        assertTrue(explainProviderError("""{"detail":"nope"}""", "400").contains("nope"))
    }

    @Test
    fun `an enormous unrecognised body is excerpted, not dumped`() {
        val huge = "x".repeat(5_000)
        assertTrue(explainProviderError(huge, null).length < 700)
    }
}
