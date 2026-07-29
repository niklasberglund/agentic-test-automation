package com.agentictest.backend.planner

import com.agentictest.model.PlanStep

/**
 * Abstraction over the Claude call so the planner's cache/validation/staleness logic can be tested
 * without an API key. The real implementation ([AnthropicClaudeClient]) uses anthropic-java
 * structured output + prompt caching; tests inject a fake.
 */
interface ClaudeClient {
    /** The model id used, for cache-key + persistence. */
    val model: String

    /** Generate the ordered plan steps for one test from the given prompt context. */
    fun generateSteps(context: PlanPromptContext): List<PlanStep>
}
