package com.agentictest.backend.api

import com.agentictest.backend.repo.BlobStore
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.Route
import io.ktor.server.routing.get

fun Route.blobRoutes(blobStore: BlobStore) {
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
