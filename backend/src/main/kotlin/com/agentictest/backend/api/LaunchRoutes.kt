package com.agentictest.backend.api

import com.agentictest.backend.device.DeviceSessionService
import com.agentictest.backend.run.LaunchService
import com.agentictest.model.StartLaunchRequest
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post

/**
 * Starting the suite from the browser, and watching it.
 *
 * There is no route that executes a plan. `POST /api/launches` starts a *process* — the suite,
 * as it would run from a terminal — and everything after that arrives on the routes that already
 * existed: the suite resolves its plans through `/api/plans/resolve` and reports through
 * `/api/execution-runs`, now carrying the launch id it was handed.
 */
fun Route.launchRoutes(launches: LaunchService, deviceSessions: DeviceSessionService) {

    post("/api/launches") {
        val request = call.receive<StartLaunchRequest>()
        if (request.appVersionId.isBlank()) throw BadRequestException("appVersionId is required")
        // The guard reads live sessions at the moment of the request rather than being handed a
        // flag, so it cannot be answering about a session that has since been closed.
        call.respond(launches.start(request) { deviceSessions.list().firstOrNull()?.id })
    }

    get("/api/launches") {
        val appVersionId = call.request.queryParameters["appVersionId"]
        val limit = call.request.queryParameters["limit"]?.toIntOrNull() ?: 50
        call.respond(launches.list(appVersionId, limit))
    }

    get("/api/launches/{id}") {
        val id = call.parameters["id"] ?: throw BadRequestException("id is required")
        call.respond(launches.detail(id))
    }

    /** A hung suite holds the device; the way out has to be something other than a restart. */
    post("/api/launches/{id}/stop") {
        val id = call.parameters["id"] ?: throw BadRequestException("id is required")
        call.respond(launches.stop(id))
    }
}
