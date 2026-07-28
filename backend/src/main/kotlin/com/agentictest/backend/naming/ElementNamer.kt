package com.agentictest.backend.naming

import com.agentictest.model.SnapshotManifest
import com.agentictest.model.TokenUsage

/**
 * A named manifest plus what the call cost. [usage] is null when no model was reached —
 * the NOOP namer, or an implementation that failed and fell back to the manifest it was
 * given. That distinction is the whole point of it being nullable: it travels out to the
 * capture response, where "no call happened" and "a call happened" are different things
 * to show the operator.
 */
data class NamedManifest(val manifest: SnapshotManifest, val usage: TokenUsage? = null)

/**
 * Proposes human names for a freshly captured screen: a slug per element, plus a
 * description of the view as a whole.
 *
 * The contract is deliberately total — an implementation returns the manifest it was
 * given rather than throwing. Naming is a convenience on top of a capture that already
 * succeeded, and a capture is the expensive, hard-to-repeat half (the operator has the
 * app on the right screen, in their hand). Losing it because an HTTP call to Anthropic
 * failed would be the wrong trade.
 */
fun interface ElementNamer {

    /**
     * @param screenshotPng the raw capture, when there is one. The hierarchy alone can't
     *   tell a primary button from a secondary one, or read text baked into an image.
     */
    fun name(manifest: SnapshotManifest, screenshotPng: ByteArray?): NamedManifest

    companion object {
        /** Leaves the crawler's `element_N` naming in place. Used when no API key is configured. */
        val NOOP = ElementNamer { manifest, _ -> NamedManifest(manifest) }
    }
}
