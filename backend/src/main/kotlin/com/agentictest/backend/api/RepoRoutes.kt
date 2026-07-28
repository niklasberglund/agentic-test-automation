package com.agentictest.backend.api

import com.agentictest.backend.repo.RepositoryService
import com.agentictest.model.CreateAppRequest
import com.agentictest.model.CreateAppVersionRequest
import com.agentictest.model.CreateLocatorRequest
import com.agentictest.model.UpdateElementRequest
import com.agentictest.model.UpdateLocatorRequest
import com.agentictest.model.UpdateViewRequest
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post

/**
 * `?includeArchived=true` opts a listing back into archived rows. Archiving is the only
 * removal M1 has, so the escape hatch is what makes an archived view or element findable
 * again — there is no un-archive endpoint yet, but a PATCH back to ACTIVE works.
 */
private fun ApplicationCall.includeArchived(): Boolean =
    request.queryParameters["includeArchived"].toBoolean()

fun Route.repoRoutes(repo: RepositoryService) {

    get("/api/apps") { call.respond(repo.listApps()) }

    post("/api/apps") {
        val req = call.receive<CreateAppRequest>()
        call.respond(HttpStatusCode.Created, repo.createApp(req.name, req.platform))
    }

    get("/api/apps/{id}/versions") {
        call.respond(repo.listVersions(call.parameters["id"]!!))
    }

    post("/api/apps/{id}/versions") {
        val req = call.receive<CreateAppVersionRequest>()
        call.respond(HttpStatusCode.Created, repo.createVersion(call.parameters["id"]!!, req.label))
    }

    get("/api/app-versions/{id}/fingerprint") {
        call.respond(mapOf("fingerprint" to repo.repoFingerprint(call.parameters["id"]!!)))
    }

    get("/api/app-versions/{id}/views") {
        call.respond(repo.listViews(call.parameters["id"]!!, call.includeArchived()))
    }

    get("/api/views/{id}") { call.respond(repo.getView(call.parameters["id"]!!)) }

    patch("/api/views/{id}") {
        val req = call.receive<UpdateViewRequest>()
        call.respond(repo.updateView(call.parameters["id"]!!, req))
    }

    /**
     * Archives by default, matching `DELETE /api/elements/{id}`. `?purge=true` is the
     * destructive variant: the view and its elements are gone, and the fingerprint is
     * freed so re-capturing the screen makes a fresh view rather than reviving this one.
     */
    delete("/api/views/{id}") {
        val id = call.parameters["id"]!!
        if (call.request.queryParameters["purge"] == "true") {
            repo.deleteView(id)
            call.respond(HttpStatusCode.NoContent)
        } else {
            call.respond(repo.archiveView(id))
        }
    }

    get("/api/views/{id}/elements") {
        call.respond(repo.listElements(call.parameters["id"]!!, call.includeArchived()))
    }

    get("/api/elements/{id}") { call.respond(repo.getElement(call.parameters["id"]!!)) }

    patch("/api/elements/{id}") {
        val req = call.receive<UpdateElementRequest>()
        call.respond(repo.updateElement(call.parameters["id"]!!, req))
    }

    delete("/api/elements/{id}") {
        call.respond(repo.archiveElement(call.parameters["id"]!!))
    }

    post("/api/elements/{id}/locators") {
        val req = call.receive<CreateLocatorRequest>()
        call.respond(HttpStatusCode.Created, repo.addLocator(call.parameters["id"]!!, req))
    }

    patch("/api/locators/{id}") {
        val req = call.receive<UpdateLocatorRequest>()
        call.respond(repo.updateLocator(call.parameters["id"]!!, req))
    }

    delete("/api/locators/{id}") {
        repo.deleteLocator(call.parameters["id"]!!)
        call.respond(HttpStatusCode.NoContent)
    }
}
