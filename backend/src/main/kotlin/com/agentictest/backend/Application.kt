package com.agentictest.backend

import com.agentictest.backend.api.blobRoutes
import com.agentictest.backend.api.deviceSessionRoutes
import com.agentictest.backend.api.planRoutes
import com.agentictest.backend.api.repoRoutes
import com.agentictest.backend.api.snapshotRoutes
import com.agentictest.backend.db.AppDatabase
import com.agentictest.backend.device.DeviceSessionException
import com.agentictest.backend.device.DeviceSessionService
import com.agentictest.backend.naming.SnapshotIngestor
import com.agentictest.backend.naming.buildElementNamer
import com.agentictest.backend.repo.BlobStore
import com.agentictest.backend.repo.NotFoundException
import com.agentictest.backend.repo.RepositoryService
import com.agentictest.model.ApiError
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.cors.routing.CORS
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.response.respond
import io.ktor.server.routing.routing
import kotlinx.serialization.json.Json
import java.nio.file.Path

val appJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = false
}

/** Everything the Ktor module needs; injectable so tests can supply an in-memory setup. */
class ServerServices(
    val repo: RepositoryService,
    val blobStore: BlobStore,
    val planner: com.agentictest.backend.planner.PlannerService,
    val ingestor: SnapshotIngestor = SnapshotIngestor(repo),
    val deviceSessions: DeviceSessionService = DeviceSessionService(repo, blobStore, ingestor),
)

fun buildServices(dataDir: Path, database: AppDatabase): ServerServices {
    val repo = RepositoryService(database.database)
    val blobStore = BlobStore(dataDir.resolve("blobs"))
    val planner = com.agentictest.backend.planner.PlannerService(
        repo = repo,
        claudeClient = com.agentictest.backend.planner.buildClaudeClient(),
        json = appJson,
        db = database.database,
    )
    return ServerServices(repo, blobStore, planner, SnapshotIngestor(repo, buildElementNamer()))
}

fun main() {
    val dataDir = Path.of(System.getenv("DATA_DIR") ?: "data")
    java.nio.file.Files.createDirectories(dataDir)
    val database = AppDatabase.sqliteFile(dataDir.resolve("agentic.db").toString())
    val services = buildServices(dataDir, database)
    val port = (System.getenv("PORT") ?: "8080").toInt()
    // Live Appium sessions hold a real device; leaking one on Ctrl-C leaves it unusable.
    Runtime.getRuntime().addShutdownHook(Thread { services.deviceSessions.closeAllBlocking() })
    embeddedServer(Netty, port = port) { module(services) }.start(wait = true)
}

fun Application.module(services: ServerServices) {
    install(ContentNegotiation) { json(appJson) }
    install(CallLogging)
    install(CORS) {
        anyHost()
        allowHeaders { true }
        allowNonSimpleContentTypes = true
        io.ktor.http.HttpMethod.DefaultMethods.forEach { allowMethod(it) }
    }
    install(StatusPages) {
        exception<NotFoundException> { call, cause ->
            call.respond(HttpStatusCode.NotFound, ApiError("not_found", cause.message))
        }
        exception<com.agentictest.backend.planner.UngroundableStepException> { call, cause ->
            call.respond(HttpStatusCode.UnprocessableEntity, ApiError("ungroundable_step", cause.message))
        }
        // Not an error the caller can retry past — a human has to look at the mapping.
        // 409: the stored plan and the repository disagree about what an element means.
        exception<com.agentictest.backend.planner.PlanStaleException> { call, cause ->
            call.respond(HttpStatusCode.Conflict, ApiError("plan_stale", cause.message))
        }
        // The device is an external dependency the operator controls, so its failures
        // read as "your emulator/Appium is unhappy", not "the server is broken".
        exception<DeviceSessionException> { call, cause ->
            call.respond(HttpStatusCode.BadGateway, ApiError("device_session_error", cause.message))
        }
        exception<BadRequestException> { call, cause ->
            call.respond(HttpStatusCode.BadRequest, ApiError("bad_request", cause.message))
        }
        exception<Throwable> { call, cause ->
            call.respond(HttpStatusCode.InternalServerError, ApiError("internal_error", cause.message))
        }
    }
    routing {
        repoRoutes(services.repo)
        snapshotRoutes(services.ingestor, services.blobStore, appJson)
        blobRoutes(services.blobStore)
        planRoutes(services.planner, appJson)
        deviceSessionRoutes(services.deviceSessions)
    }
}
