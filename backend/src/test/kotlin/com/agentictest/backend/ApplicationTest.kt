package com.agentictest.backend

import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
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
}
