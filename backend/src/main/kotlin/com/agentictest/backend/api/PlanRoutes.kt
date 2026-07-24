package com.agentictest.backend.api

import com.agentictest.backend.planner.PlannerService
import com.agentictest.model.HealRequest
import com.agentictest.model.ReportRunRequest
import com.agentictest.model.ResolveRequest
import io.ktor.http.HttpStatusCode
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

    post("/api/plans/{id}/heal") {
        val req = call.receive<HealRequest>()
        call.respond(planner.heal(call.parameters["id"]!!, req.failureMessage))
    }

    get("/api/plans") {
        call.respond(planner.listPlans(call.request.queryParameters["testKey"]))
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
}
