package com.agentictest.backend

import com.agentictest.backend.llm.ModelCatalog
import com.agentictest.backend.llm.ModelSettingsService
import com.agentictest.model.ModelSettingsDto
import com.agentictest.model.TokenUsage
import io.ktor.client.request.get
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ModelSettingsTest {

    @Test
    fun `an empty settings table resolves to the models that used to be compiled in`() {
        val rig = TestRig()
        assertEquals(ModelCatalog.DEFAULT_PLANNER_MODEL, rig.modelSettings.plannerModel)
        assertEquals(ModelCatalog.DEFAULT_NAMING_MODEL, rig.modelSettings.namingModel)
    }

    /**
     * The property, not a snapshot taken at construction. Both clients are built once at startup,
     * so if this ever became a captured `val` the UI's dropdown would silently need a restart —
     * which is the entire feature.
     */
    @Test
    fun `an update is visible to the next read without rebuilding anything`() {
        val rig = TestRig()
        val settings = rig.modelSettings
        settings.update(ModelSettingsDto("moonshotai/kimi-k3", "anthropic/claude-haiku-4.5"))

        assertEquals("moonshotai/kimi-k3", settings.plannerModel)
        assertEquals("anthropic/claude-haiku-4.5", settings.namingModel)
    }

    @Test
    fun `a stored choice survives a restart`() {
        val rig = TestRig()
        rig.modelSettings.update(ModelSettingsDto("openai/gpt-5.2", "moonshotai/kimi-k3"))

        // A second service over the same database is what a restart looks like from here.
        val reloaded = ModelSettingsService(rig.db.database)
        assertEquals("openai/gpt-5.2", reloaded.plannerModel)
        assertEquals("moonshotai/kimi-k3", reloaded.namingModel)
    }

    @Test
    fun `the catalog is served for the dropdowns`() = testApplication {
        val rig = TestRig()
        application { module(rig.services()) }

        val body = client.get("/api/models").bodyAsText()
        assertTrue(body.contains("\"anthropic/claude-sonnet-5\""))
        assertTrue(body.contains("\"moonshotai/kimi-k3\""))
    }

    @Test
    fun `a slug outside the catalog is accepted`() = testApplication {
        val rig = TestRig()
        application { module(rig.services()) }

        // The catalog is a shortlist, not a whitelist — OpenRouter is the authority on what
        // exists, and a model shipped this morning must not have to wait for a backend release.
        val res = client.put("/api/settings/models") {
            contentType(ContentType.Application.Json)
            setBody("""{"plannerModel":"some-lab/brand-new-model","namingModel":"moonshotai/kimi-k3"}""")
        }
        assertEquals(HttpStatusCode.OK, res.status)
        assertEquals("some-lab/brand-new-model", rig.modelSettings.plannerModel)
    }

    /**
     * The one rule with teeth. A text-only namer does not fail — it names elements from the
     * mechanical description alone and the capture lands looking fine, which is worse than an
     * error and is exactly what the screenshot is there to prevent.
     */
    @Test
    fun `a model that cannot see is refused for naming`() = testApplication {
        val rig = TestRig()
        application { module(rig.services()) }

        val res = client.put("/api/settings/models") {
            contentType(ContentType.Application.Json)
            setBody("""{"plannerModel":"qwen/qwen3-max","namingModel":"qwen/qwen3-max"}""")
        }
        assertEquals(HttpStatusCode.BadRequest, res.status)
        // And nothing was written: a rejected pair must not half-apply.
        assertEquals(ModelCatalog.DEFAULT_PLANNER_MODEL, rig.modelSettings.plannerModel)
    }

    /** The same model is fine for planning, which never sends an image. */
    @Test
    fun `a text-only model is accepted for planning`() = testApplication {
        val rig = TestRig()
        application { module(rig.services()) }

        val res = client.put("/api/settings/models") {
            contentType(ContentType.Application.Json)
            setBody("""{"plannerModel":"qwen/qwen3-max","namingModel":"anthropic/claude-sonnet-5"}""")
        }
        assertEquals(HttpStatusCode.OK, res.status)
    }

    /**
     * `TokenUsage.model` stays off the wire until something sets it, which is what keeps every
     * pre-existing exact-JSON assertion — and any client that never sees a naming call — unchanged.
     */
    @Test
    fun `token usage names its model only when there is one`() {
        assertNull(TokenUsage(10, 5).model)
        assertFalse(appJson.encodeToString(TokenUsage(10, 5)).contains("model"))
        assertTrue(
            appJson.encodeToString(TokenUsage(10, 5, model = "moonshotai/kimi-k3"))
                .contains("\"model\":\"moonshotai/kimi-k3\""),
        )
    }

    /**
     * A scrolling capture names each frame separately and the operator is owed one number. They
     * are always the same model in practice — the setting is read once per call from one service —
     * but a sum across two models names neither, rather than picking whichever came first.
     */
    @Test
    fun `summed usage keeps the model only while the parts agree`() {
        val a = TokenUsage(10, 5, model = "anthropic/claude-opus-5")
        val b = TokenUsage(20, 7, model = "anthropic/claude-opus-5")
        assertEquals("anthropic/claude-opus-5", (a + b).model)

        val other = TokenUsage(1, 1, model = "moonshotai/kimi-k3")
        assertNull((a + other).model)
    }
}
