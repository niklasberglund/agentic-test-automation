package com.agentictest.backend.api

import com.agentictest.backend.planner.PlannerService
import com.agentictest.model.PlanStatus
import com.agentictest.model.ReportRunRequest
import com.agentictest.model.ResolveRequest
import io.ktor.http.HttpStatusCode
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.serialization.json.Json

fun Route.planRoutes(planner: PlannerService, @Suppress("UNUSED_PARAMETER") json: Json) {

    post("/api/plans/resolve") {
        val req = call.receive<ResolveRequest>()
        call.respond(planner.resolve(req))
    }

    // `?status=FAILED` is how the report reads planning failures — attempts that could not be
    // grounded, which produce no run and so appear nowhere else.
    get("/api/plans") {
        val status = call.request.queryParameters["status"]?.let {
            runCatching { PlanStatus.valueOf(it.uppercase()) }.getOrNull()
                ?: throw BadRequestException("unknown plan status '$it'")
        }
        call.respond(planner.listPlans(call.request.queryParameters["testKey"], status))
    }

    delete("/api/plans/{id}") {
        planner.invalidatePlan(call.parameters["id"]!!)
        call.respond(HttpStatusCode.NoContent)
    }

    post("/api/execution-runs") {
        val req = call.receive<ReportRunRequest>()
        planner.reportRun(req)
        call.respond(HttpStatusCode.Accepted)
    }

    get("/api/execution-runs") {
        call.respond(planner.listRuns())
    }

    get("/api/execution-runs/{id}") {
        call.respond(planner.getRun(call.parameters["id"]!!))
    }

    // Read-only by design. Tools are declared in the test suite's code and registered by running
    // it; a write route here would let the catalog claim a tool that does not exist.
    get("/api/app-versions/{id}/tools") {
        call.respond(planner.tools.list(call.parameters["id"]!!))
    }
}
