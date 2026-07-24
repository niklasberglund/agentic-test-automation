package com.agentictest.crawler

import com.agentictest.model.AppDto
import com.agentictest.model.AppVersionDto
import com.agentictest.model.CreateAppRequest
import com.agentictest.model.CreateAppVersionRequest
import com.agentictest.model.SnapshotManifest
import com.agentictest.model.SnapshotResult
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlinx.serialization.json.Json

/** Thin HTTP client the crawler uses to register apps/versions and upload snapshots. */
class BackendClient(
    private val baseUrl: String,
    private val client: HttpClient = HttpClient(CIO),
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = false },
) : AutoCloseable {

    suspend fun createApp(name: String, platform: String): AppDto {
        val body = json.encodeToString(CreateAppRequest.serializer(), CreateAppRequest(name, platform))
        val resp = client.post("$baseUrl/api/apps") {
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        return json.decodeFromString(AppDto.serializer(), resp.bodyAsText())
    }

    suspend fun createVersion(appId: String, label: String): AppVersionDto {
        val body = json.encodeToString(CreateAppVersionRequest.serializer(), CreateAppVersionRequest(label))
        val resp = client.post("$baseUrl/api/apps/$appId/versions") {
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        return json.decodeFromString(AppVersionDto.serializer(), resp.bodyAsText())
    }

    suspend fun listApps(): List<AppDto> {
        val resp = client.get("$baseUrl/api/apps")
        return json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(AppDto.serializer()), resp.bodyAsText())
    }

    suspend fun uploadSnapshot(
        appVersionId: String,
        manifest: SnapshotManifest,
        screenshot: ByteArray?,
        pageSource: ByteArray?,
    ): SnapshotResult {
        val manifestJson = json.encodeToString(SnapshotManifest.serializer(), manifest)
        val resp = client.post("$baseUrl/api/app-versions/$appVersionId/snapshots") {
            setBody(
                MultiPartFormDataContent(
                    formData {
                        append("manifest", manifestJson)
                        screenshot?.let {
                            append("screenshot", it, Headers.build { append(HttpHeaders.ContentDisposition, "filename=screenshot.png") })
                        }
                        pageSource?.let {
                            append("pageSource", it, Headers.build { append(HttpHeaders.ContentDisposition, "filename=source.xml") })
                        }
                    },
                ),
            )
        }
        return json.decodeFromString(SnapshotResult.serializer(), resp.bodyAsText())
    }

    override fun close() = client.close()
}
