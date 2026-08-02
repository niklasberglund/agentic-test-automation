package com.agentictest.backend

import com.agentictest.backend.api.blobRoutes
import com.agentictest.backend.api.deviceSessionRoutes
import com.agentictest.backend.api.planRoutes
import com.agentictest.backend.api.launchRoutes
import com.agentictest.backend.api.repoRoutes
import com.agentictest.backend.api.snapshotRoutes
import com.agentictest.backend.db.AppDatabase
import com.agentictest.backend.device.DeviceSessionException
import com.agentictest.backend.device.DeviceSessionService
import com.agentictest.backend.api.settingsRoutes
import com.agentictest.backend.llm.LlmProviderException
import com.agentictest.backend.llm.ModelSettingsService
import com.agentictest.backend.naming.SnapshotIngestor
import com.agentictest.backend.naming.buildElementNamer
import com.agentictest.backend.repo.BlobStore
import com.agentictest.backend.repo.NotFoundException
import com.agentictest.backend.repo.RepositoryService
import com.agentictest.backend.run.ConflictException
import com.agentictest.backend.run.LaunchService
import com.agentictest.backend.run.SuiteConfigException
import com.agentictest.backend.run.SuiteLauncher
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
    val modelSettings: ModelSettingsService,
    val ingestor: SnapshotIngestor = SnapshotIngestor(repo),
    val deviceSessions: DeviceSessionService = DeviceSessionService(repo, blobStore, ingestor),
    val suiteLauncher: SuiteLauncher = SuiteLauncher(),
    val launches: LaunchService = LaunchService(planner.db, repo, planner, suiteLauncher),
)

fun buildServices(dataDir: Path, database: AppDatabase): ServerServices {
    val repo = RepositoryService(database.database)
    val blobStore = BlobStore(dataDir.resolve("blobs"))
    // Built before either client, and shared by both: it is the thing that makes the model a
    // runtime choice rather than a constructor argument.
    val modelSettings = ModelSettingsService(database.database)
    val planner = com.agentictest.backend.planner.PlannerService(
        repo = repo,
        plannerClient = com.agentictest.backend.planner.buildPlannerClient(modelSettings),
        json = appJson,
        db = database.database,
    )
    return ServerServices(
        repo,
        blobStore,
        planner,
        modelSettings,
        SnapshotIngestor(repo, buildElementNamer(modelSettings)),
    )
}

fun main() {
    val dataDir = Path.of(System.getenv("DATA_DIR") ?: "data")
    java.nio.file.Files.createDirectories(dataDir)
    val database = AppDatabase.sqliteFile(dataDir.resolve("agentic.db").toString())
    val services = buildServices(dataDir, database)
    val port = (System.getenv("PORT") ?: "8080").toInt()
    // A launch left open by a previous process can never finish, because whatever would have
    // noticed is gone. Close them before serving, so "running" keeps meaning what it says.
    services.launches.closeOrphans()
    // Live Appium sessions hold a real device; leaking one on Ctrl-C leaves it unusable. A
    // suite subprocess is the same bargain: what this process started, this process stops.
    Runtime.getRuntime().addShutdownHook(
        Thread {
            services.suiteLauncher.stopAll()
            services.deviceSessions.closeAllBlocking()
        },
    )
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
        // The device is an external dependency the operator controls, so its failures
        // read as "your emulator/Appium is unhappy", not "the server is broken".
        exception<DeviceSessionException> { call, cause ->
            call.respond(HttpStatusCode.BadGateway, ApiError("device_session_error", cause.message))
        }
        // Same shape, different dependency: the request was well-formed and the model provider
        // refused it. `cause.message` carries what the provider itself said — see
        // `withProviderDetail`, which exists because "400: Provider returned error" is not an
        // answer anyone can act on.
        exception<LlmProviderException> { call, cause ->
            call.respond(HttpStatusCode.BadGateway, ApiError("llm_provider_error", cause.message))
        }
        // The device and the suite are each single-occupancy, and a second claim on one is the
        // operator's to resolve — not an error in the request they made.
        exception<ConflictException> { call, cause ->
            call.respond(HttpStatusCode.Conflict, ApiError("conflict", cause.message))
        }
        exception<SuiteConfigException> { call, cause ->
            call.respond(HttpStatusCode.BadRequest, ApiError("suite_config_error", cause.message))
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
        deviceSessionRoutes(services.deviceSessions) { services.suiteLauncher.runningLaunchId() }
        settingsRoutes(services.modelSettings)
        launchRoutes(services.launches, services.deviceSessions)
    }
}
