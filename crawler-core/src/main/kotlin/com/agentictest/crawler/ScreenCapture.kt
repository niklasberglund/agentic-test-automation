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
        val elements = nodes.filter { it.isInteresting() }.map { node ->
            SnapshotElement(
                description = node.describe(),
                kind = node.guessKind(),
                boundingBox = node.bounds?.let { BoundingBox(it.x1, it.y1, it.width, it.height) },
                locators = LocatorSynthesizer.synthesize(node, counts),
            )
        }
        return SnapshotManifest(
            fingerprint = ViewFingerprint.fingerprint(nodes),
            suggestedSlug = suggestedSlug,
            elements = elements,
        )
    }

    /** A node is worth capturing if it is actionable or carries a label. */
    private fun UiNode.isInteresting(): Boolean =
        clickable || isEditable || checkable || scrollable ||
            contentDesc.isNotBlank() || text.isNotBlank()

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
