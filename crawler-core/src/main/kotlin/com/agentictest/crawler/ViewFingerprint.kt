package com.agentictest.crawler

import java.security.MessageDigest

/**
 * sha256 of the structural skeleton: class + resource-id + tree shape (depth), in document order.
 * Text and bounds are stripped, so the fingerprint is invariant to dynamic content but sensitive
 * to structural change. This is the crawler's dedup key for a screen.
 */
object ViewFingerprint {

    fun fingerprint(xml: String): String = fingerprint(UiHierarchyParser.parse(xml))

    fun fingerprint(nodes: List<UiNode>): String {
        val skeleton = nodes.joinToString("\n") { "${it.depth}:${it.className}:${it.resourceId}" }
        return MessageDigest.getInstance("SHA-256").digest(skeleton.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
}
