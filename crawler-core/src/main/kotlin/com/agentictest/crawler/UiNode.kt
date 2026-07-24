package com.agentictest.crawler

import org.w3c.dom.Document
import org.w3c.dom.Element
import javax.xml.parsers.DocumentBuilderFactory

/** A parsed uiautomator2 `<node>` with the attributes the crawler cares about. */
data class UiNode(
    val className: String,
    val resourceId: String,
    val contentDesc: String,
    val text: String,
    val clickable: Boolean,
    val checkable: Boolean,
    val scrollable: Boolean,
    val enabled: Boolean,
    val password: Boolean,
    val bounds: BoundsRect?,
    val depth: Int,
    /** 0-based index among siblings; part of the absolute XPath fallback. */
    val siblingIndex: Int,
    val parent: UiNode?,
) {
    val isEditable: Boolean get() = className.contains("EditText") || password
}

data class BoundsRect(val x1: Int, val y1: Int, val x2: Int, val y2: Int) {
    val width get() = x2 - x1
    val height get() = y2 - y1
}

object UiHierarchyParser {

    /** Parse uiautomator2 page-source XML into a flat, document-order list of [UiNode]s. */
    fun parse(xml: String): List<UiNode> {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            // Harden against XXE — this is untrusted device output.
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            isExpandEntityReferences = false
        }
        val doc: Document = factory.newDocumentBuilder()
            .parse(xml.byteInputStream(Charsets.UTF_8))
        val out = mutableListOf<UiNode>()
        val root = doc.documentElement ?: return out
        walk(root, depth = 0, parent = null, out)
        return out
    }

    private fun walk(element: Element, depth: Int, parent: UiNode?, out: MutableList<UiNode>) {
        val children = element.childNodes
        var siblingIndex = 0
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child is Element && child.tagName == "node") {
                val node = child.toUiNode(depth, siblingIndex, parent)
                out += node
                walk(child, depth + 1, node, out)
                siblingIndex++
            }
        }
    }

    private fun Element.toUiNode(depth: Int, siblingIndex: Int, parent: UiNode?) = UiNode(
        className = attr("class"),
        resourceId = attr("resource-id"),
        contentDesc = attr("content-desc"),
        text = attr("text"),
        clickable = attr("clickable") == "true",
        checkable = attr("checkable") == "true",
        scrollable = attr("scrollable") == "true",
        enabled = attr("enabled").let { it.isEmpty() || it == "true" },
        password = attr("password") == "true",
        bounds = parseBounds(attr("bounds")),
        depth = depth,
        siblingIndex = siblingIndex,
        parent = parent,
    )

    private fun Element.attr(name: String): String = getAttribute(name) ?: ""

    private val BOUNDS_RE = Regex("""\[(-?\d+),(-?\d+)]\[(-?\d+),(-?\d+)]""")

    private fun parseBounds(raw: String): BoundsRect? {
        val m = BOUNDS_RE.matchEntire(raw) ?: return null
        val (x1, y1, x2, y2) = m.destructured
        return BoundsRect(x1.toInt(), y1.toInt(), x2.toInt(), y2.toInt())
    }
}
