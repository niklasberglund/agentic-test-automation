package com.agentictest.backend.api

import com.agentictest.backend.naming.SnapshotIngestor
import com.agentictest.backend.repo.BlobStore
import com.agentictest.model.SnapshotManifest
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.PartData
import io.ktor.http.content.forEachPart
import io.ktor.server.request.receiveMultipart
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import io.ktor.utils.io.readRemaining
import kotlinx.io.readByteArray
import kotlinx.serialization.json.Json

/**
 * `POST /api/app-versions/{id}/snapshots` — multipart body:
 *   - `manifest`   : JSON [SnapshotManifest] (fingerprint, suggested slug, elements)
 *   - `screenshot` : PNG bytes (optional)
 *   - `pageSource` : uiautomator2 XML bytes (optional)
 * Backend dedups by (appVersion, fingerprint).
 */
fun Route.snapshotRoutes(ingestor: SnapshotIngestor, blobStore: BlobStore, json: Json) {
    post("/api/app-versions/{id}/snapshots") {
        val appVersionId = call.parameters["id"]!!
        var manifest: SnapshotManifest? = null
        var screenshotBlob: String? = null
        var pageSourceBlob: String? = null
        // Kept alongside the blob hash: naming reads the pixels, and re-reading them from
        // the blob store to do it would be a round trip for bytes we just had in hand.
        var screenshotPng: ByteArray? = null

        val multipart = call.receiveMultipart()
        multipart.forEachPart { part ->
            when (part) {
                is PartData.FormItem -> if (part.name == "manifest") {
                    manifest = json.decodeFromString(SnapshotManifest.serializer(), part.value)
                }
                is PartData.FileItem -> {
                    val bytes = part.provider().readRemaining().readByteArray()
                    when (part.name) {
                        "screenshot" -> {
                            screenshotPng = bytes
                            screenshotBlob = blobStore.put(bytes)
                        }
                        "pageSource" -> pageSourceBlob = blobStore.put(bytes)
                    }
                }
                else -> {}
            }
            part.dispose()
        }

        val m = manifest
        if (m == null) {
            call.respond(HttpStatusCode.BadRequest, mapOf("error" to "missing manifest part"))
            return@post
        }
        val result = ingestor.ingest(appVersionId, m, screenshotPng, screenshotBlob, pageSourceBlob)
        call.respond(if (result.created) HttpStatusCode.Created else HttpStatusCode.OK, result)
    }
}
