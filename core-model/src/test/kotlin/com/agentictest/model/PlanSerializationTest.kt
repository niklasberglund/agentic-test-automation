package com.agentictest.model

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PlanSerializationTest {

    private val json = Json {
        prettyPrint = false
        encodeDefaults = false
    }

    private val sampleFixture = """
        {"schemaVersion":1,"testKey":"user-can-log-in-with-valid-credentials","appVersionId":"av_01H","steps":[{"id":"s1","description":"enter username","action":"TYPE_TEXT","targetElementRef":"login.username_field","inputData":"standard_user"},{"id":"s2","description":"enter password","action":"TYPE_TEXT","targetElementRef":"login.password_field","inputData":"secret_sauce"},{"id":"s3","description":"tap the login button","action":"TAP","targetElementRef":"login.login_button","expectedViewAfter":"products"},{"id":"s4","description":"products list is shown","action":"ASSERT","assertion":{"kind":"VISIBLE","targetElementRef":"products.list"}}]}
    """.trimIndent()

    @Test
    fun `plan round-trips through JSON`() {
        val plan = json.decodeFromString<Plan>(sampleFixture)
        assertEquals(PLAN_SCHEMA_VERSION, plan.schemaVersion)
        assertEquals("user-can-log-in-with-valid-credentials", plan.testKey)
        assertEquals(4, plan.steps.size)
        assertEquals(Action.TYPE_TEXT, plan.steps[0].action)
        assertEquals("standard_user", plan.steps[0].inputData)
        assertEquals(Action.ASSERT, plan.steps[3].action)
        assertEquals(AssertionKind.VISIBLE, plan.steps[3].assertion?.kind)
    }

    @Test
    fun `re-encoding the DSL is byte-stable and idempotent`() {
        val plan = json.decodeFromString<Plan>(sampleFixture)
        val encodedOnce = json.encodeToString(Plan.serializer(), plan)
        // Decoding the fixture and re-encoding must reproduce the canonical fixture bytes.
        assertEquals(sampleFixture, encodedOnce)
        // And a further decode/encode cycle must be a fixed point.
        val encodedTwice = json.encodeToString(Plan.serializer(), json.decodeFromString<Plan>(encodedOnce))
        assertEquals(encodedOnce, encodedTwice)
    }

    @Test
    fun `optional null fields are omitted from output`() {
        val plan = Plan(
            schemaVersion = PLAN_SCHEMA_VERSION,
            testKey = "t",
            appVersionId = "av",
            steps = listOf(PlanStep(id = "s1", description = "back", action = Action.PRESS_BACK)),
        )
        val encoded = json.encodeToString(Plan.serializer(), plan)
        assertTrue("targetElementRef" !in encoded) { "null optionals should be omitted: $encoded" }
        assertTrue("inputData" !in encoded)
        assertEquals(plan, json.decodeFromString<Plan>(encoded))
    }
}
