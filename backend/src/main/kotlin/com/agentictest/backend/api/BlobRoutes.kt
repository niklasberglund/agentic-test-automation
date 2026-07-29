package com.agentictest.backend.api

import com.agentictest.backend.repo.BlobStore
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.utils.io.toByteArray
import kotlinx.serialization.Serializable

/** The hash a stored blob is addressed by. */
@Serializable
data class BlobRef(val hash: String)

fun Route.blobRoutes(blobStore: BlobStore) {
    /**
     * Store raw bytes, get the content hash back. Idempotent by construction — the same bytes
     * always yield the same hash and overwrite nothing — so a client may re-upload freely.
     * `test-library` uses it to park a failure screenshot/page source before referencing the
     * hashes from the run report.
     */
    post("/api/blobs") {
        val bytes = call.receiveChannel().toByteArray()
        if (bytes.isEmpty()) throw BadRequestException("empty blob")
        call.respond(HttpStatusCode.Created, BlobRef(blobStore.put(bytes)))
    }

    get("/api/blobs/{hash}") {
        val hash = call.parameters["hash"]!!
        val bytes = blobStore.get(hash)
        if (bytes == null) {
            call.respond(HttpStatusCode.NotFound)
            return@get
        }
        call.respondBytes(bytes, contentType = sniffContentType(bytes))
    }
}

/** Blobs are content-addressed without a stored MIME type; sniff the common cases. */
private fun sniffContentType(bytes: ByteArray): ContentType = when {
    bytes.size >= 8 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() &&
        bytes[2] == 'N'.code.toByte() && bytes[3] == 'G'.code.toByte() -> ContentType.Image.PNG
    bytes.isNotEmpty() && bytes[0] == '<'.code.toByte() -> ContentType.Application.Xml
    else -> ContentType.Application.OctetStream
}
