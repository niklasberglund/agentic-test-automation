package com.agentictest.backend

import com.agentictest.backend.naming.ScreenNamesPojo
import com.agentictest.backend.planner.pojo.PlanPojo
import com.openai.models.chat.completions.ChatCompletionCreateParams
import org.junit.jupiter.api.Test

/**
 * The JSON schema the SDK derives from [PlanPojo] and [ScreenNamesPojo] must survive the SDK's own
 * local validation.
 *
 * This needs no API key: `responseFormat(Class)` derives and validates the schema while the params
 * are built, long before anything is sent. Without this test the failure mode is a 500 from
 * `/api/plans/resolve` on a live run — the schema is only derived when a cache miss reaches the
 * model, so every unit test with a faked PlannerModelClient stays green. The naming half fails
 * even more quietly: a namer that throws is caught by design, so the capture just lands unnamed.
 *
 * The rule it guards: a nested-object property must not carry `@JsonPropertyDescription`. Jackson
 * renders that as `allOf: [ {schema}, {description} ]`, and the validator demands exactly one of
 * `type`/`anyOf`/`$ref` per property. Describe the nested class with `@JsonClassDescription`.
 */
class PlanPojoSchemaTest {

    @Test
    fun `the plan schema passes the SDK's local validation`() {
        ChatCompletionCreateParams.builder()
            .model("anthropic/claude-opus-5")
            .maxCompletionTokens(16000L)
            .addUserMessage("plan a test")
            .responseFormat(PlanPojo::class.java)
            .build()
    }

    @Test
    fun `the naming schema passes the SDK's local validation`() {
        ChatCompletionCreateParams.builder()
            .model("anthropic/claude-opus-5")
            .maxCompletionTokens(8000L)
            .addUserMessage("name this screen")
            .responseFormat(ScreenNamesPojo::class.java)
            .build()
    }
}
