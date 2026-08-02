package com.agentictest.backend.planner

import com.agentictest.backend.llm.OpenRouterClient
import com.agentictest.backend.llm.ModelSettingsService
import com.agentictest.backend.llm.cachedTextPart
import com.agentictest.backend.llm.requireStructuredOutput
import com.agentictest.backend.llm.textPart
import com.agentictest.backend.llm.withProviderDetail
import com.agentictest.backend.llm.withReasoning
import com.agentictest.backend.planner.pojo.AssertionPojo
import com.agentictest.backend.planner.pojo.PlanPojo
import com.agentictest.backend.planner.pojo.PlanStepPojo
import com.agentictest.model.Action
import com.agentictest.model.Assertion
import com.agentictest.model.PlanStep
import com.openai.client.OpenAIClient
import com.openai.models.chat.completions.ChatCompletionCreateParams

/**
 * Real planner client: `openai-java` structured output ([PlanPojo]) over OpenRouter, with the
 * stable instructions and the rendered repo context as two system content parts and a cache
 * breakpoint on the second. Only exercised on a cache miss; the plan cache is the primary
 * economics.
 */
class OpenRouterPlannerClient(
    private val client: OpenAIClient,
    private val settings: ModelSettingsService,
    private val maxTokens: Long = 16000L,
) : PlannerModelClient {

    override val model: String get() = settings.plannerModel

    override fun generateSteps(context: PlanPromptContext): List<PlanStep> {
        // Snapshot the model for this call: it is read twice below, and the operator could change
        // it between the two reads. A request whose logged model is not the one it was sent to is
        // worse than useless when a plan comes back wrong.
        val model = this.model

        val params = ChatCompletionCreateParams.builder()
            .model(model)
            .maxCompletionTokens(maxTokens)
            .withReasoning()
            .requireStructuredOutput()
            .addSystemMessageOfArrayOfContentParts(
                listOf(
                    textPart(context.systemInstructions),
                    cachedTextPart(context.repoContext),
                ),
            )
            .addUserMessage(context.userPrompt)
            .responseFormat(PlanPojo::class.java)
            .build()

        val completion = withProviderDetail("plan generation", model) {
            client.chat().completions().create(params)
        }
        completion.usage().ifPresent { usage ->
            logger.info(
                "planner call: model={} cachedInputTokens={} inputTokens={} outputTokens={}",
                model,
                usage.promptTokensDetails().flatMap { it.cachedTokens() }.orElse(0),
                usage.promptTokens(),
                usage.completionTokens(),
            )
        }

        val pojo: PlanPojo = completion.choices()
            .firstNotNullOfOrNull { it.message().content().orElse(null) }
            ?: throw IllegalStateException("planner returned no structured output")

        return (pojo.steps ?: emptyList()).map { it.toPlanStep() }
    }

    companion object {
        private val logger = org.slf4j.LoggerFactory.getLogger(OpenRouterPlannerClient::class.java)
    }
}

/**
 * Blank is absent, everywhere an optional field can arrive blank.
 *
 * Strict JSON-schema mode makes **every** property required, so a model with nothing to say for
 * an optional field returns `""` rather than omitting it — where Anthropic's structured output
 * simply left it out. The plan DSL's contract is null-means-absent, and the difference is not
 * cosmetic: `PlanValidator` rejects any non-CALL_TOOL step whose `toolRef` is non-null, so an
 * empty string there fails *every* plan, burns the one allowed retry, and surfaces as
 * `UngroundableStepException` on a plan that is in fact perfectly groundable.
 *
 * Normalising here rather than loosening the validator: the validator's rule is right, and this
 * is the boundary where the wire's idea of "nothing" becomes the DSL's. Internal so
 * `PlanStepMappingTest` can pin it without a network call — this is the kind of bug that only
 * shows up against a live model, which is exactly why it needs a test that doesn't need one.
 */
internal fun PlanStepPojo.toPlanStep() = PlanStep(
    id = id ?: "s",
    description = description ?: "",
    action = action,
    targetElementRef = targetElementRef.orNullIfBlank(),
    inputData = inputData.orNullIfBlank(),
    // Likewise for the one nested object: strict mode fills it in on every step, and an
    // assertion hanging off a TAP is not something any consumer should have to reason about.
    assertion = assertion?.takeIf { action == Action.ASSERT }?.toAssertion(),
    expectedViewAfter = expectedViewAfter.orNullIfBlank(),
    toolRef = toolRef.orNullIfBlank(),
    // Nameless pairs are dropped rather than keyed on "" — an unnamed argument cannot be
    // matched to a parameter, so PlanValidator should see it as a missing required one.
    toolArgs = toolArgs
        ?.mapNotNull { arg -> arg.name?.takeIf { it.isNotBlank() }?.let { it to (arg.value ?: "") } }
        ?.toMap()
        ?.takeIf { it.isNotEmpty() },
)

private fun AssertionPojo.toAssertion() = Assertion(
    kind = kind,
    targetElementRef = targetElementRef.orNullIfBlank(),
    expected = expected.orNullIfBlank(),
)

private fun String?.orNullIfBlank(): String? = this?.takeIf { it.isNotBlank() }

/**
 * Builds the real client from `OPENROUTER_API_KEY`. Used by the running server only.
 *
 * Unlike the namer there is no keyless fallback: naming degrades to `element_N` slugs and the
 * capture still lands, but a planner that cannot plan has nothing to return. Without a key the
 * failure surfaces on the first `/api/plans/resolve` — see [MissingApiKeyPlannerClient].
 */
fun buildPlannerClient(settings: ModelSettingsService): PlannerModelClient {
    val client = OpenRouterClient.buildOrNull() ?: return MissingApiKeyPlannerClient(settings)
    return OpenRouterPlannerClient(client, settings)
}

/**
 * Stands in when there is no API key, so the backend still starts and everything that is not the
 * planner still works — capture, curation, the whole report. It fails at the call, not at
 * startup, and says which variable is missing rather than surfacing an SDK error about a null
 * credential.
 */
class MissingApiKeyPlannerClient(private val settings: ModelSettingsService) : PlannerModelClient {
    override val model: String get() = settings.plannerModel
    override fun generateSteps(context: PlanPromptContext): List<PlanStep> =
        throw IllegalStateException("OPENROUTER_API_KEY is not set; the planner cannot generate a plan")
}
