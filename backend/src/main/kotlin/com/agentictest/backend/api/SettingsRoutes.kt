package com.agentictest.backend.api

import com.agentictest.backend.llm.ModelCatalog
import com.agentictest.backend.llm.ModelSettingsService
import com.agentictest.model.ModelSettingsDto
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.put

fun Route.settingsRoutes(settings: ModelSettingsService) {

    /** The curated dropdown list. Static — see [ModelCatalog] for why it is not fetched live. */
    get("/api/models") {
        call.respond(ModelCatalog.OPTIONS)
    }

    get("/api/settings/models") {
        call.respond(settings.current())
    }

    put("/api/settings/models") {
        val req = call.receive<ModelSettingsDto>()
        call.respond(settings.update(req.validated()))
    }
}

/**
 * Two rules, and deliberately only two.
 *
 * A slug outside [ModelCatalog] is **accepted**: the catalog is a curated shortlist, not a
 * whitelist, and OpenRouter is the authority on what exists. Rejecting the unknown would make
 * every new model wait for a backend release.
 *
 * A slug the catalog knows to be **text-only** is rejected for naming. That is not a taste
 * judgement — the naming call is a screenshot plus an element table, and a model that cannot see
 * the screenshot names elements from the mechanical description alone, which is the exact outcome
 * element naming exists to avoid. It fails silently and expensively: the capture still lands, the
 * names are just quietly worse. An unknown slug is not checked, because the same reasoning that
 * makes the catalog non-exhaustive makes it unable to rule on what is not in it.
 */
private fun ModelSettingsDto.validated(): ModelSettingsDto {
    if (plannerModel.isBlank()) throw BadRequestException("plannerModel must not be blank")
    if (namingModel.isBlank()) throw BadRequestException("namingModel must not be blank")
    if (ModelCatalog.isKnownTextOnly(namingModel)) {
        throw BadRequestException(
            "$namingModel cannot read images, and element naming is driven by the screenshot",
        )
    }
    return ModelSettingsDto(plannerModel.trim(), namingModel.trim())
}
