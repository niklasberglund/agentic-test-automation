package com.agentictest.backend.planner

import com.agentictest.backend.planner.pojo.AssertionPojo
import com.agentictest.backend.planner.pojo.PlanPojo
import com.agentictest.backend.planner.pojo.PlanStepPojo
import com.agentictest.model.Assertion
import com.agentictest.model.PlanStep
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.models.messages.CacheControlEphemeral
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.TextBlockParam
import com.anthropic.models.messages.ThinkingConfigAdaptive

/**
 * Real planner client: anthropic-java structured output ([PlanPojo]) over a cached system prefix
 * (stable instructions + rendered repo context with an ephemeral cache breakpoint). Only exercised
 * on a cache miss; the plan cache is the primary economics.
 */
class AnthropicClaudeClient(
    private val client: com.anthropic.client.AnthropicClient,
    override val model: String = "claude-opus-5",
    private val maxTokens: Long = 16000L,
) : ClaudeClient {

    override fun generateSteps(context: PlanPromptContext): List<PlanStep> {
        val params = MessageCreateParams.builder()
            .model(model)
            .maxTokens(maxTokens)
            .thinking(ThinkingConfigAdaptive.builder().build())
            .systemOfTextBlockParams(
                listOf(
                    TextBlockParam.builder().text(context.systemInstructions).build(),
                    TextBlockParam.builder()
                        .text(context.repoContext)
                        .cacheControl(CacheControlEphemeral.builder().build())
                        .build(),
                ),
            )
            .outputConfig(PlanPojo::class.java)
            .addUserMessage(context.userPrompt)
            .build()

        val message = client.messages().create(params)
        val usage = message.usage()
        logger.info(
            "planner call: model={} cacheReadInputTokens={} inputTokens={} outputTokens={}",
            model,
            usage.cacheReadInputTokens().orElse(0),
            usage.inputTokens(),
            usage.outputTokens(),
        )

        val pojo: PlanPojo = message.content().stream()
            .flatMap { it.text().stream() }
            .map { it.text() }
            .findFirst()
            .orElseThrow { IllegalStateException("planner returned no structured output") }

        return (pojo.steps ?: emptyList()).map { it.toPlanStep() }
    }

    private fun PlanStepPojo.toPlanStep() = PlanStep(
        id = id ?: "s",
        description = description ?: "",
        action = action,
        targetElementRef = targetElementRef,
        inputData = inputData,
        assertion = assertion?.toAssertion(),
        expectedViewAfter = expectedViewAfter,
        toolRef = toolRef,
        // Nameless pairs are dropped rather than keyed on "" — an unnamed argument cannot be
        // matched to a parameter, so PlanValidator should see it as a missing required one.
        toolArgs = toolArgs
            ?.mapNotNull { arg -> arg.name?.takeIf { it.isNotBlank() }?.let { it to (arg.value ?: "") } }
            ?.toMap()
            ?.takeIf { it.isNotEmpty() },
    )

    private fun AssertionPojo.toAssertion() = Assertion(
        kind = kind,
        targetElementRef = targetElementRef,
        expected = expected,
    )

    companion object {
        private val logger = org.slf4j.LoggerFactory.getLogger(AnthropicClaudeClient::class.java)
    }
}

/** Builds the real client from `ANTHROPIC_API_KEY` (via `fromEnv()`). Used by the running server only. */
fun buildClaudeClient(): ClaudeClient =
    AnthropicClaudeClient(AnthropicOkHttpClient.fromEnv())
