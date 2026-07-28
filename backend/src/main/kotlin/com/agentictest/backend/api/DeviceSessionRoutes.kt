package com.agentictest.backend.api

import com.agentictest.backend.device.DeviceSessionService
import com.agentictest.model.CaptureRequest
import com.agentictest.model.CreateDeviceSessionRequest
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post

/**
 * The interactive counterpart to `crawl snapshot`: open a session, drive the app by hand,
 * and POST `/capture` for each screen worth keeping.
 */
fun Route.deviceSessionRoutes(sessions: DeviceSessionService) {

    get("/api/device-sessions") { call.respond(sessions.list()) }

    post("/api/device-sessions") {
        val req = call.receive<CreateDeviceSessionRequest>()
        call.respond(HttpStatusCode.Created, sessions.start(req))
    }

    get("/api/device-sessions/{id}") {
        call.respond(sessions.get(call.parameters["id"]!!))
    }

    post("/api/device-sessions/{id}/capture") {
        val req = call.receive<CaptureRequest>()
        val result = sessions.capture(call.parameters["id"]!!, req.suggestedSlug)
        call.respond(if (result.created) HttpStatusCode.Created else HttpStatusCode.OK, result)
    }

    delete("/api/device-sessions/{id}") {
        sessions.end(call.parameters["id"]!!)
        call.respond(HttpStatusCode.NoContent)
    }
}
