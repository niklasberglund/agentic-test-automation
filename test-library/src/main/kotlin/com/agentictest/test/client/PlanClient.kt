package com.agentictest.test.client

import com.agentictest.model.ReportRunRequest
import com.agentictest.model.ResolveRequest
import com.agentictest.model.ResolveResponse
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Blocking HTTP client the runner uses to fetch plans and report runs. */
class PlanClient(
    private val backendUrl: String,
    private val client: HttpClient = defaultClient(),
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = false },
) : AutoCloseable {

    companion object {
        /**
         * `resolve` is a cache hit almost always — but on a miss it blocks on the planner's
         * Claude call, which routinely runs tens of seconds and may retry once after validation.
         * Ktor's default request timeout is far below that, so an un-configured client turns a
         * legitimate re-plan into `HttpRequestTimeoutException` and fails a test that would
         * have passed. Generous on purpose: the ceiling exists to catch a hung backend, not to
         * bound how long a model may think.
         */
        const val PLANNER_TIMEOUT_MS = 180_000L

        private val logger = org.slf4j.LoggerFactory.getLogger(PlanClient::class.java)

        fun defaultClient(): HttpClient = HttpClient(CIO) {
            install(HttpTimeout) {
                requestTimeoutMillis = PLANNER_TIMEOUT_MS
                connectTimeoutMillis = 10_000
                socketTimeoutMillis = PLANNER_TIMEOUT_MS
            }
        }
    }

    class PlanRequestException(val status: Int, val body: String) :
        RuntimeException("planner request failed ($status): $body")

    fun resolve(request: ResolveRequest): ResolveResponse = runBlocking {
        val resp = client.post("$backendUrl/api/plans/resolve") {
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(ResolveRequest.serializer(), request))
        }
        if (!resp.status.isOk()) throw PlanRequestException(resp.status.value, resp.bodyAsText())
        json.decodeFromString(ResolveResponse.serializer(), resp.bodyAsText())
    }

    /**
     * Park bytes in the backend's blob store and return the hash, or null if the upload failed.
     * Null rather than throwing: this is only ever called to attach a diagnostic to a run that
     * is already failing, and a backend hiccup here must not replace the real failure.
     */
    fun uploadBlob(bytes: ByteArray): String? = runBlocking {
        runCatching {
            val resp = client.post("$backendUrl/api/blobs") {
                contentType(ContentType.Application.OctetStream)
                setBody(bytes)
            }
            if (!resp.status.isOk()) return@runCatching null
            // One field, read generically: this module has no serialization plugin, so a
            // @Serializable DTO here would compile to nothing.
            json.parseToJsonElement(resp.bodyAsText()).jsonObject["hash"]?.jsonPrimitive?.content
        }.getOrNull()
    }

    /**
     * Report a finished run. Never throws — a reporting failure must not turn a passing test red,
     * nor mask why a failing one failed — but it is **loud**, because the run report is the only
     * record a run leaves behind and a silently dropped one means the run simply never happened
     * as far as the UI is concerned. A version-skewed backend rejecting the payload is exactly
     * the case that motivated this: the tests drove the device and vanished.
     */
    fun reportRun(request: ReportRunRequest) = runBlocking {
        val outcome = runCatching {
            client.post("$backendUrl/api/execution-runs") {
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(ReportRunRequest.serializer(), request))
            }
        }
        val resp = outcome.getOrNull()
        if (resp == null) {
            logger.warn("Could not report run for plan {}: {}", request.planId, outcome.exceptionOrNull()?.message)
        } else if (!resp.status.isOk()) {
            logger.warn(
                "Backend rejected the run report for plan {} ({}): {}",
                request.planId, resp.status.value, resp.bodyAsText(),
            )
        }
        Unit
    }

    private fun HttpStatusCode.isOk() = value in 200..299

    override fun close() = client.close()
}
