package com.agentictest.backend.llm

import com.agentictest.model.ModelOptionDto

/**
 * The models offered in the UI's two dropdowns.
 *
 * Curated and hardcoded rather than fetched from OpenRouter's `/models` at startup. The live
 * catalog is thousands of entries wide, most of which cannot do structured output at all, and a
 * list that changes underneath the operator turns "which model planned this?" into a question
 * with no stable answer. Every entry here was checked against the live catalog for
 * `structured_outputs` support, which is not optional: both call sites read the response back as
 * a typed POJO and have no prose fallback.
 *
 * The list is not a whitelist. [com.agentictest.backend.api.settingsRoutes] accepts a slug that
 * is not in it — OpenRouter is the authority on what exists, and a curated list that cannot be
 * escaped goes stale the week a model ships.
 */
object ModelCatalog {

    /**
     * `vision` is load-bearing, not decoration. The namer sends a screenshot, and that picture is
     * the entire reason the call is worth making — the hierarchy already knows a node is a
     * clickable TextView at (48, 1290), and only the image knows it is the "forgot your
     * password?" link. A text-only model would name screens from the element table alone, which
     * is the outcome this feature exists to avoid, so one must never be offered for naming.
     */
    val OPTIONS: List<ModelOptionDto> = listOf(
        ModelOptionDto("anthropic/claude-opus-5", "Claude Opus 5", vision = true),
        ModelOptionDto("anthropic/claude-sonnet-5", "Claude Sonnet 5", vision = true),
        ModelOptionDto("anthropic/claude-fable-5", "Claude Fable 5", vision = true),
        ModelOptionDto("anthropic/claude-haiku-4.5", "Claude Haiku 4.5", vision = true),
        ModelOptionDto("moonshotai/kimi-k3", "Kimi K3", vision = true),
        ModelOptionDto("openai/gpt-5.2", "GPT-5.2", vision = true),
        ModelOptionDto("google/gemini-3.1-pro-preview", "Gemini 3.1 Pro", vision = true),
        ModelOptionDto("deepseek/deepseek-v4-pro", "DeepSeek V4 Pro", vision = false),
        ModelOptionDto("qwen/qwen3-max", "Qwen3 Max", vision = false),
    )

    /** Both defaults are what was compiled in before the model became selectable. */
    const val DEFAULT_PLANNER_MODEL = "anthropic/claude-opus-5"
    const val DEFAULT_NAMING_MODEL = "anthropic/claude-opus-5"

    fun find(slug: String): ModelOptionDto? = OPTIONS.firstOrNull { it.slug == slug }

    /**
     * A slug this catalog knows to be text-only. An unknown slug returns false: the escape hatch
     * exists because the catalog is incomplete, so it cannot also be the arbiter of what a model
     * outside it can do.
     */
    fun isKnownTextOnly(slug: String): Boolean = find(slug)?.vision == false
}
