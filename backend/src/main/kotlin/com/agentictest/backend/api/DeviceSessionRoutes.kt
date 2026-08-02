package com.agentictest.backend.api

import com.agentictest.backend.device.DeviceSessionService
import com.agentictest.model.CaptureRequest
import com.agentictest.model.CreateDeviceSessionRequest
import com.agentictest.model.ScrollCaptureRequest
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
 *
 * [suiteRunning] is the other half of the launch guard. A running suite has its own Appium
 * session on the same device, and a capture taken while it drives the app photographs whatever
 * screen the test happened to be on — a view that looks captured and is wrong. The launch route
 * refuses in the other direction for the same reason.
 */
fun Route.deviceSessionRoutes(sessions: DeviceSessionService, suiteRunning: () -> String? = { null }) {

    get("/api/device-sessions") { call.respond(sessions.list()) }

    post("/api/device-sessions") {
        val req = call.receive<CreateDeviceSessionRequest>()
        suiteRunning()?.let {
            throw com.agentictest.backend.run.ConflictException(
                "test run $it is running the suite on this device — wait for it or stop it first",
            )
        }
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

    /**
     * Always 200, never 201: the loop can create a view or add to one that already exists,
     * and after several frames "was anything created" is no longer the interesting half of
     * the answer — `framesCaptured` and `elementsAdded` are.
     */
    post("/api/device-sessions/{id}/capture-scrolling") {
        val req = call.receive<ScrollCaptureRequest>()
        call.respond(sessions.captureScrolling(call.parameters["id"]!!, req.suggestedSlug, req.maxFrames))
    }

    delete("/api/device-sessions/{id}") {
        sessions.end(call.parameters["id"]!!)
        call.respond(HttpStatusCode.NoContent)
    }
}
