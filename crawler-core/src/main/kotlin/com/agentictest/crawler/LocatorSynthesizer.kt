package com.agentictest.crawler

import com.agentictest.model.CreateLocatorRequest
import com.agentictest.model.LocatorStrategy

/**
 * Produces locator candidates for a node in preference order:
 *   accessibility id → unique resource-id → UiSelector text → absolute XPath (priority 99).
 * Preferred candidates get ascending priorities (0,1,2,…); the XPath fallback is always 99.
 */
object LocatorSynthesizer {

    private const val XPATH_PRIORITY = 99

    fun synthesize(node: UiNode, resourceIdCounts: Map<String, Int>): List<CreateLocatorRequest> {
        val candidates = mutableListOf<CreateLocatorRequest>()
        var priority = 0

        if (node.contentDesc.isNotBlank()) {
            candidates += CreateLocatorRequest(LocatorStrategy.ACCESSIBILITY_ID, node.contentDesc, priority++)
        }
        if (node.resourceId.isNotBlank() && resourceIdCounts[node.resourceId] == 1) {
            candidates += CreateLocatorRequest(LocatorStrategy.RESOURCE_ID, node.resourceId, priority++)
        }
        if (node.text.isNotBlank()) {
            candidates += CreateLocatorRequest(
                LocatorStrategy.UIAUTOMATOR,
                "new UiSelector().text(${quote(node.text)})",
                priority++,
            )
        }
        candidates += CreateLocatorRequest(LocatorStrategy.XPATH, absoluteXPath(node), XPATH_PRIORITY)
        return candidates
    }

    /** Counts resource-id occurrences across a page so we only trust unique ones. */
    fun resourceIdCounts(nodes: List<UiNode>): Map<String, Int> =
        nodes.filter { it.resourceId.isNotBlank() }
            .groupingBy { it.resourceId }
            .eachCount()

    private fun absoluteXPath(node: UiNode): String {
        val segments = ArrayDeque<String>()
        var current: UiNode? = node
        while (current != null) {
            val cls = current.className.ifBlank { "*" }
            segments.addFirst("$cls[${current.siblingIndex + 1}]")
            current = current.parent
        }
        return "/hierarchy/" + segments.joinToString("/")
    }

    private fun quote(s: String): String = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}
