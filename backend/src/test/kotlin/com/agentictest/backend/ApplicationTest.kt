package com.agentictest.backend

import com.agentictest.backend.naming.NamedManifest
import com.agentictest.backend.naming.SnapshotIngestor
import com.agentictest.model.TokenUsage
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ApplicationTest {

    @Test
    fun `apps endpoint starts empty`() = testApplication {
        val rig = TestRig()
        application { module(rig.services()) }

        val res = client.get("/api/apps")
        assertEquals(HttpStatusCode.OK, res.status)
        assertEquals("[]", res.bodyAsText())
    }

    @Test
    fun `create app then list returns it`() = testApplication {
        val rig = TestRig()
        application { module(rig.services()) }

        val created = client.post("/api/apps") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"demo","platform":"android"}""")
        }
        assertEquals(HttpStatusCode.Created, created.status)
        assertTrue(created.bodyAsText().contains("\"name\":\"demo\""))

        val listed = client.get("/api/apps").bodyAsText()
        assertTrue(listed.contains("demo"))
    }

    @Test
    fun `snapshot multipart ingest creates then dedups`() = testApplication {
        val rig = TestRig()
        application { module(rig.services()) }

        val app = rig.repo.createApp("demo", "android")
        val version = rig.repo.createVersion(app.id, "1.0")

        val manifest = """
            {"fingerprint":"fp-http","suggestedSlug":"screen",
             "elements":[{"description":"user","kind":"INPUT",
                          "locators":[{"strategy":"RESOURCE_ID","value":"user","priority":0}]}]}
        """.trimIndent()

        suspend fun ingest() = client.post("/api/app-versions/${version.id}/snapshots") {
            setBody(
                MultiPartFormDataContent(
                    formData {
                        append("manifest", manifest)
                        append(
                            "screenshot",
                            byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte()),
                            Headers.build { append(HttpHeaders.ContentDisposition, "filename=shot.png") },
                        )
                        append(
                            "pageSource",
                            "<hierarchy/>".toByteArray(),
                            Headers.build { append(HttpHeaders.ContentDisposition, "filename=src.xml") },
                        )
                    },
                ),
            )
        }

        val first = ingest()
        assertEquals(HttpStatusCode.Created, first.status)
        val second = ingest()
        assertEquals(HttpStatusCode.OK, second.status)
        assertEquals(1, rig.repo.listViews(version.id).size)
    }

    /**
     * The wire shape, not just the DTO: `appJson` sets `encodeDefaults = false`, so a field
     * that holds its default is absent from the response. `tokenUsage` defaults to null and
     * must therefore appear when — and only when — a model was actually called. The web UI's
     * toast reads this field and nothing else.
     */
    @Test
    fun `token usage is serialized on the capture response`() = testApplication {
        val rig = TestRig()
        val ingestor = SnapshotIngestor(rig.repo) { manifest, _ ->
            NamedManifest(manifest, TokenUsage(inputTokens = 1200, outputTokens = 340))
        }
        application { module(rig.services(ingestor)) }

        val app = rig.repo.createApp("demo", "android")
        val version = rig.repo.createVersion(app.id, "1.0")
        val manifest = """
            {"fingerprint":"fp-usage","suggestedSlug":"screen",
             "elements":[{"description":"user","kind":"INPUT",
                          "locators":[{"strategy":"RESOURCE_ID","value":"user","priority":0}]}]}
        """.trimIndent()

        suspend fun ingest() = client.post("/api/app-versions/${version.id}/snapshots") {
            setBody(MultiPartFormDataContent(formData { append("manifest", manifest) }))
        }.bodyAsText()

        val first = ingest()
        assertTrue(
            first.contains("\"tokenUsage\":{\"inputTokens\":1200,\"outputTokens\":340}"),
            "capture response must carry the token usage, got: $first",
        )
        // The re-capture dedups, so no model is reached and the field drops out entirely.
        assertTrue(!ingest().contains("tokenUsage"), "a deduped capture must report no usage")
    }

    /** The route, not just the repo call — the purge flag and the 204 live here. */
    @Test
    fun `purge delete removes the view over http`() = testApplication {
        val rig = TestRig()
        application { module(rig.services()) }

        val app = rig.repo.createApp("demo", "android")
        val version = rig.repo.createVersion(app.id, "1.0")
        val view = rig.repo.ingestSnapshot(
            version.id,
            com.agentictest.model.SnapshotManifest(
                fingerprint = "fp-del",
                suggestedSlug = "screen",
                elements = listOf(
                    com.agentictest.model.SnapshotElement(
                        "user",
                        com.agentictest.model.ElementKind.INPUT,
                        null,
                        listOf(
                            com.agentictest.model.CreateLocatorRequest(
                                com.agentictest.model.LocatorStrategy.RESOURCE_ID, "user", 0,
                            ),
                        ),
                    ),
                ),
            ),
            null,
            null,
        )

        val res = client.delete("/api/views/${view.viewId}?purge=true")
        assertEquals(HttpStatusCode.NoContent, res.status, res.bodyAsText())
        assertTrue(rig.repo.listViews(version.id, includeArchived = true).isEmpty())
    }
}
