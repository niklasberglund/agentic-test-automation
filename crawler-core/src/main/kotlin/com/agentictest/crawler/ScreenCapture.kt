package com.agentictest.crawler

import com.agentictest.model.BoundingBox
import com.agentictest.model.ElementKind
import com.agentictest.model.SnapshotElement
import com.agentictest.model.SnapshotManifest

/**
 * Turns a uiautomator2 page-source dump into a [SnapshotManifest]: the interesting elements
 * (with synthesized locators + kind guesses) plus the structural fingerprint. Pure and testable;
 * the live device interaction (getPageSource/screenshot) lives in the CLI.
 */
object ScreenCapture {

    fun buildManifest(pageSourceXml: String, suggestedSlug: String): SnapshotManifest {
        val nodes = UiHierarchyParser.parse(pageSourceXml)
        val counts = LocatorSynthesizer.resourceIdCounts(nodes)
        // Both computed over *every* parsed node, not just the interesting ones: whether a
        // content-desc identifies one element or labels a class of them is a fact about the
        // screen, and suppressed labels are part of the screen.
        val identityCounts = ElementIdentity.FrameCounts(nodes)
        // Threaded through the whole list so genuinely indistinguishable elements are told
        // apart by occurrence — see [ElementIdentity].
        val occurrences = mutableMapOf<String, Int>()
        val elements = nodes.filter { it.isInteresting() }.map { node ->
            SnapshotElement(
                description = node.describe(),
                kind = node.guessKind(),
                boundingBox = node.bounds?.let { BoundingBox(it.x1, it.y1, it.width, it.height) },
                locators = LocatorSynthesizer.synthesize(node, counts),
                identityKey = ElementIdentity.key(node, identityCounts, occurrences),
            )
        }
        return SnapshotManifest(
            fingerprint = ViewFingerprint.fingerprint(nodes),
            suggestedSlug = suggestedSlug,
            elements = elements,
        )
    }

    /**
     * A node is worth capturing if it is actionable or carries a label — except when it
     * is only the label *of* something actionable, in which case the actionable ancestor
     * already represents it. See [isRedundantLabel].
     */
    private fun UiNode.isInteresting(): Boolean =
        if (isActionable) true else (contentDesc.isNotBlank() || text.isNotBlank()) && !isRedundantLabel()

    private val UiNode.isActionable: Boolean
        get() = clickable || isEditable || checkable || scrollable

    /**
     * The button-label problem: a `Button` or clickable container holding a `TextView`
     * yields two elements for one tappable thing, and the inner one cannot be tapped.
     * A single real screen produced 169 elements this way.
     *
     * A non-actionable labelled node is redundant when a clickable ancestor already
     * carries a label of its own — the ancestor is both the thing you tap and the thing
     * you can name, so the child adds nothing.
     *
     * The ancestor-has-its-own-label condition is the safety catch: when a clickable
     * container is unlabelled, its child's text is the *only* way to identify it, so
     * both are kept. Free-standing text with no clickable ancestor is never dropped
     * either — headings, values and error messages are legitimate assertion targets.
     */
    private fun UiNode.isRedundantLabel(): Boolean {
        var ancestor = parent
        while (ancestor != null) {
            if (ancestor.clickable) {
                return ancestor.contentDesc.isNotBlank() || ancestor.text.isNotBlank()
            }
            ancestor = ancestor.parent
        }
        return false
    }

    private fun UiNode.guessKind(): ElementKind = when {
        isEditable -> ElementKind.INPUT
        className.contains("CheckBox") || checkable -> ElementKind.CHECKBOX
        className.contains("Button") -> ElementKind.BUTTON
        className.contains("ImageView") && clickable -> ElementKind.IMAGE
        clickable && text.isBlank() && contentDesc.isNotBlank() -> ElementKind.BUTTON
        className.contains("TextView") && !clickable -> ElementKind.TEXT
        scrollable -> ElementKind.CONTAINER
        else -> ElementKind.OTHER
    }

    private fun UiNode.describe(): String {
        val label = listOf(contentDesc, text).firstOrNull { it.isNotBlank() }
        val short = className.substringAfterLast('.')
        return if (label != null) "$short: $label" else short
    }
}
