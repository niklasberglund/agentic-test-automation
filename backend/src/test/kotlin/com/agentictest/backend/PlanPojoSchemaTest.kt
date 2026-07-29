package com.agentictest.backend

import com.agentictest.backend.planner.pojo.PlanPojo
import com.anthropic.models.messages.MessageCreateParams
import org.junit.jupiter.api.Test

/**
 * The JSON schema the SDK derives from [PlanPojo] must survive the SDK's own local validation.
 *
 * This needs no API key: `outputConfig(Class)` derives and validates the schema while the params
 * are built, long before anything is sent. Without this test the failure mode is a 500 from
 * `/api/plans/resolve` on a live run — the schema is only derived when a cache miss reaches Claude,
 * so every unit test with a faked ClaudeClient stays green.
 *
 * The rule it guards: a nested-object property must not carry `@JsonPropertyDescription`. Jackson
 * renders that as `allOf: [ {schema}, {description} ]`, and the validator demands exactly one of
 * `type`/`anyOf`/`$ref` per property. Describe the nested class with `@JsonClassDescription`.
 */
class PlanPojoSchemaTest {

    @Test
    fun `the plan schema passes the SDK's local validation`() {
        MessageCreateParams.builder()
            .model("claude-opus-5")
            .maxTokens(16000L)
            .outputConfig(PlanPojo::class.java)
            .addUserMessage("plan a test")
            .build()
    }
}
