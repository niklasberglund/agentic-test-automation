package com.agentictest.backend.llm

import com.openai.client.OpenAIClient
import com.openai.client.okhttp.OpenAIOkHttpClient
import com.openai.core.JsonValue
import com.openai.errors.OpenAIServiceException
import com.openai.models.chat.completions.ChatCompletionCreateParams
import com.openai.models.chat.completions.ChatCompletionContentPartText
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The one HTTP client both LLM-backed features share.
 *
 * OpenRouter's API is OpenAI-compatible chat-completions — there is no Anthropic-native
 * `/v1/messages` there — so this is the `openai-java` SDK with its base URL moved. Using that
 * SDK rather than hand-rolling the calls is what keeps structured output working the way it did
 * before: `responseFormat(SomePojo::class.java)` derives the JSON schema from the same
 * Jackson-annotated POJOs that drove Anthropic's `outputConfig`, and validates it locally while
 * the params are built.
 *
 * One client, not one per feature: the planner and the namer differ only in which model they
 * name per call, and the model is a request field.
 */
object OpenRouterClient {

    const val BASE_URL = "https://openrouter.ai/api/v1"

    /** Null when there is no key — the callers turn that into "this feature is off", not a crash. */
    fun buildOrNull(): OpenAIClient? {
        val key = System.getenv("OPENROUTER_API_KEY")
        if (key.isNullOrBlank()) return null
        return OpenAIOkHttpClient.builder()
            .baseUrl(BASE_URL)
            .apiKey(key)
            // OpenRouter attributes usage to an app by these two headers. They are optional to
            // the API and useful on the dashboard, which is the only place this spend is visible
            // per-feature.
            .putHeader("HTTP-Referer", "https://github.com/agentic-testing-framework")
            .putHeader("X-Title", "agentic-testing-framework")
            .build()
    }
}

/**
 * Refuse to route this request to a provider that would ignore `response_format`.
 *
 * The same model is served by several providers on OpenRouter and only some of them honour
 * structured output. Without this, a plan can come back as prose from a provider chosen for
 * latency, and the failure surfaces as "planner returned no structured output" long after the
 * fact. `require_parameters` makes OpenRouter route only to endpoints that support every
 * parameter in the request.
 */
fun ChatCompletionCreateParams.Builder.requireStructuredOutput(): ChatCompletionCreateParams.Builder =
    putAdditionalBodyProperty("provider", JsonValue.from(mapOf("require_parameters" to true)))

/**
 * Ask for extended reasoning where the model has it.
 *
 * Replaces Anthropic's `ThinkingConfigAdaptive`. OpenRouter normalises this across families and
 * drops it for models that have no such mode, so it is safe to send unconditionally — which
 * matters, because the model is now the operator's choice and this code cannot know what it
 * supports.
 */
fun ChatCompletionCreateParams.Builder.withReasoning(): ChatCompletionCreateParams.Builder =
    putAdditionalBodyProperty("reasoning", JsonValue.from(mapOf("enabled" to true)))

/**
 * A cached prompt prefix, expressed the way OpenRouter wants it.
 *
 * `cache_control` on the last content part of the prefix is the OpenAI-compatible spelling of
 * Anthropic's ephemeral cache breakpoint; providers that do their own implicit caching ignore it.
 * It is only worth setting on something large and stable — the planner's rendered repo context.
 */
fun cachedTextPart(text: String): ChatCompletionContentPartText =
    ChatCompletionContentPartText.builder()
        .text(text)
        .putAdditionalProperty("cache_control", JsonValue.from(mapOf("type" to "ephemeral")))
        .build()

fun textPart(text: String): ChatCompletionContentPartText =
    ChatCompletionContentPartText.builder().text(text).build()

/**
 * A call the model provider refused. Carries what the provider actually said.
 *
 * Distinct from an internal error because it is not one: the backend built a valid request and an
 * upstream dependency rejected it, which is the same shape as [DeviceSessionException] and gets
 * the same 502.
 */
class LlmProviderException(message: String, cause: Throwable) : RuntimeException(message, cause)

/**
 * Run an LLM call, and if the provider refuses it, say **what it said**.
 *
 * The SDK's exception message is the status line and nothing else — `400: Provider returned
 * error` — while the body holds the sentence that explains it. OpenRouter nests that twice: its
 * own generic message, then `metadata.provider_name`, then `metadata.raw`, a JSON *string*
 * holding the upstream provider's own error object. Only the innermost one is ever useful.
 *
 * A real example, and the reason this exists: routing to a provider that advertises structured
 * output but rejects it for the account produced `400: Provider returned error` and nothing more.
 * The body said `structured_outputs not supported in your workspace` — the whole diagnosis, one
 * layer down, thrown away.
 *
 * Every unwrapping step is best-effort and falls back to the layer above it. A parser that threw
 * while explaining a failure would replace the real error with its own, which is the one outcome
 * worse than the terse message this replaces.
 */
fun <T> withProviderDetail(what: String, model: String, block: () -> T): T = try {
    block()
} catch (e: OpenAIServiceException) {
    val body = runCatching { e.body().toString() }.getOrNull().orEmpty()
    throw LlmProviderException(
        "$what failed on $model (HTTP ${e.statusCode()}): ${explainProviderError(body, e.message)}",
        e,
    )
}

/**
 * Split from the catch above so it can be tested against a real captured error body, without
 * constructing an SDK exception. Internal for `ProviderErrorTest`.
 */
internal fun explainProviderError(body: String, fallback: String?): String {
    val detailed = runCatching {
        val error = Json.parseToJsonElement(body).jsonObject["error"]!!.jsonObject
        val message = error["message"]?.jsonPrimitive?.contentOrNull
        val metadata = error["metadata"] as? JsonObject
        val provider = metadata?.get("provider_name")?.jsonPrimitive?.contentOrNull
        val raw = metadata?.get("raw")?.jsonPrimitive?.contentOrNull
        val upstream = raw?.let {
            runCatching {
                Json.parseToJsonElement(it).jsonObject["error"]?.jsonObject
                    ?.get("message")?.jsonPrimitive?.contentOrNull
            }.getOrNull() ?: it
        }
        listOfNotNull(
            message,
            provider?.let { "provider: $it" },
            upstream?.takeIf { it != message },
        ).joinToString(" — ")
    }.getOrNull()

    return detailed?.takeIf { it.isNotBlank() }
        ?: body.take(BODY_EXCERPT).ifBlank { fallback ?: "no detail" }
}

/** Long enough to hold an unrecognised error shape; short enough not to be a log dump. */
private const val BODY_EXCERPT = 600
