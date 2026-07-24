package com.agentictest.backend.repo

import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

/** Content-addressed blob storage on the filesystem: `data/blobs/<sha256>`. */
class BlobStore(private val root: Path) {

    init {
        Files.createDirectories(root)
    }

    fun put(bytes: ByteArray): String {
        val hash = sha256Hex(bytes)
        val target = root.resolve(hash)
        if (!Files.exists(target)) {
            val tmp = root.resolve("$hash.tmp")
            Files.write(tmp, bytes)
            Files.move(tmp, target)
        }
        return hash
    }

    fun get(hash: String): ByteArray? {
        val target = root.resolve(hash)
        return if (Files.exists(target)) Files.readAllBytes(target) else null
    }

    companion object {
        fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }
    }
}
