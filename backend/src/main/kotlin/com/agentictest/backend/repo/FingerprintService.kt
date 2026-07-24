package com.agentictest.backend.repo

import java.security.MessageDigest

/**
 * Deterministic sha256 over the *curated* ACTIVE repository content. Volatile fields
 * (ids, health counts, timestamps, blob refs, bounding boxes) are excluded so that the
 * fingerprint changes only when grounding-relevant content changes — which is exactly
 * when cached plans must be re-planned.
 */
object FingerprintService {

    /** Field separator (ASCII unit separator) unlikely to appear in repo content. */
    private const val SEP = '\u001F'

    fun fingerprint(views: List<RepoView>): String {
        val canonical = buildString {
            views.sortedBy { it.slug }.forEach { view ->
                append("V").append(view.slug).append(SEP).append(view.description).append('\n')
                view.elements.sortedBy { it.slug }.forEach { el ->
                    append("E").append(el.slug)
                        .append(SEP).append(el.description)
                        .append(SEP).append(el.kind.name).append('\n')
                    el.locators
                        .sortedWith(compareBy({ it.priority }, { it.strategy.name }, { it.value }))
                        .forEach { loc ->
                            append("L").append(loc.strategy.name)
                                .append(SEP).append(loc.value)
                                .append(SEP).append(loc.priority).append('\n')
                        }
                }
            }
        }
        return sha256Hex(canonical.toByteArray(Charsets.UTF_8))
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}
