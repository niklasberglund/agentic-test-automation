package com.agentictest.test.client

import com.agentictest.model.HealRequest
import com.agentictest.model.ReportRunRequest
import com.agentictest.model.ResolveRequest
import com.agentictest.model.ResolveResponse
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json

/** Blocking HTTP client the runner uses to fetch/heal plans and report runs. */
class PlanClient(
    private val backendUrl: String,
    private val client: HttpClient = HttpClient(CIO),
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = false },
) : AutoCloseable {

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

    fun heal(planId: String, failureMessage: String): ResolveResponse = runBlocking {
        val resp = client.post("$backendUrl/api/plans/$planId/heal") {
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(HealRequest.serializer(), HealRequest("", failureMessage)))
        }
        if (!resp.status.isOk()) throw PlanRequestException(resp.status.value, resp.bodyAsText())
        json.decodeFromString(ResolveResponse.serializer(), resp.bodyAsText())
    }

    fun reportRun(request: ReportRunRequest) = runBlocking {
        client.post("$backendUrl/api/execution-runs") {
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(ReportRunRequest.serializer(), request))
        }
        Unit
    }

    private fun HttpStatusCode.isOk() = value in 200..299

    override fun close() = client.close()
}
