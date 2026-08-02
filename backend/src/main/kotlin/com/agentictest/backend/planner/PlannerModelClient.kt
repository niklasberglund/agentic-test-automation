package com.agentictest.backend.planner

import com.agentictest.model.PlanStep

/**
 * Abstraction over the planning call so the planner's cache/validation/staleness logic can be
 * tested without an API key. The real implementation ([OpenRouterPlannerClient]) uses
 * `openai-java` structured output against OpenRouter; tests inject a fake.
 */
interface PlannerModelClient {
    /**
     * The model id used, for cache-key + persistence.
     *
     * Read on every resolve rather than captured once, because the operator picks the model at
     * runtime. Since it is part of [PlanCacheKey], a change lands as a fresh generation rather
     * than by quietly replaying a plan some other model wrote.
     */
    val model: String

    /** Generate the ordered plan steps for one test from the given prompt context. */
    fun generateSteps(context: PlanPromptContext): List<PlanStep>
}
