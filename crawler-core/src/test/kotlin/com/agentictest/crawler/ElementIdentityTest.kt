package com.agentictest.crawler

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ElementIdentityTest {

    // ---- building frames ----------------------------------------------------

    private fun node(
        className: String = "android.widget.TextView",
        resourceId: String = "",
        contentDesc: String = "",
        text: String = "",
    ) = UiNode(
        className = className,
        resourceId = resourceId,
        contentDesc = contentDesc,
        text = text,
        clickable = false,
        checkable = false,
        scrollable = false,
        enabled = true,
        password = false,
        bounds = null,
        depth = 0,
        siblingIndex = 0,
        parent = null,
    )

    private class Subtree(val self: UiNode, val children: List<Subtree>)

    private fun UiNode.with(vararg children: Subtree) = Subtree(this, children.toList())
    private fun UiNode.leaf() = Subtree(this, emptyList())

    /**
     * Document order with depth and parent filled in, which is what the parser produces and
     * what row scoping walks.
     */
    private fun frame(vararg roots: Subtree): List<UiNode> {
        val out = mutableListOf<UiNode>()
        fun walk(subtree: Subtree, depth: Int, parent: UiNode?, siblingIndex: Int) {
            val self = subtree.self.copy(depth = depth, parent = parent, siblingIndex = siblingIndex)
            out += self
            subtree.children.forEachIndexed { index, child -> walk(child, depth + 1, self, index) }
        }
        roots.forEachIndexed { index, root -> walk(root, 0, null, index) }
        return out
    }

    /** Keys for a whole frame, the way `ScreenCapture` produces them. */
    private fun keys(nodes: List<UiNode>): List<String> {
        val counts = ElementIdentity.FrameCounts(nodes)
        val occurrences = mutableMapOf<String, Int>()
        return nodes.map { ElementIdentity.key(it, counts, occurrences) }
    }

    private fun keys(vararg nodes: UiNode): List<String> = keys(nodes.toList())

    /**
     * A product row as a real catalog renders it: the title is unique, the price is shared
     * with a dozen other products, and the image has a generic description and no text at
     * all. Only the title identifies itself.
     */
    private fun productRow(title: String, price: String) =
        node(className = "android.widget.RelativeLayout", resourceId = "com.app:id/itemRL").with(
            node(className = "android.widget.ImageView", resourceId = "com.app:id/productIV", contentDesc = "Product Image").leaf(),
            node(resourceId = "com.app:id/titleTV", contentDesc = "Product Title", text = title).leaf(),
            node(resourceId = "com.app:id/priceTV", contentDesc = "Product Price", text = price).leaf(),
        )

    /** The key of the cell with [suffix] in the row whose title is [title]. */
    private fun cellKey(nodes: List<UiNode>, keys: List<String>, title: String, suffix: String): String {
        val row = nodes.first { it.text == title }.parent
        return keys[nodes.indexOfFirst { it.parent === row && it.resourceId.endsWith(suffix) }]
    }

    // ---- the ladder ---------------------------------------------------------

    @Test
    fun `a one-off content-desc identifies the element`() {
        val cart = node(resourceId = "com.app:id/cartRL", contentDesc = "View cart")
        assertEquals(listOf("${ElementIdentity.FORMAT}desc:View cart#0"), keys(cart))
    }

    /** No description, but the developer named it and named it once. */
    @Test
    fun `a one-off resource-id is the fallback`() {
        assertEquals(listOf("${ElementIdentity.FORMAT}id:com.app:id/banner#0"), keys(node(resourceId = "com.app:id/banner")))
    }

    /**
     * Every row carries the *same* `content-desc` and varies only in its text. Keying on the
     * best locator gave all four rows `Product Title#0..#3`, so the second screenful of a
     * scrolling capture collided with the first and the loop reported itself exhausted.
     */
    @Test
    fun `rows sharing a generic content-desc are told apart by their text`() {
        val rows = listOf(
            node(resourceId = "com.app:id/titleTV", contentDesc = "Product Title", text = "Sauce Labs Onesie"),
            node(resourceId = "com.app:id/titleTV", contentDesc = "Product Title", text = "Sauce Labs Backpack"),
            node(resourceId = "com.app:id/titleTV", contentDesc = "Product Title", text = "T-Shirt (pink)"),
        )
        val keys = keys(rows)

        assertEquals(keys.size, keys.toSet().size, "each product row must have its own identity")
        assertTrue(keys.all { it.endsWith("#0") }, "distinct rows must not need the ordinal to differ")
    }

    /**
     * The narrow cost of falling back to text: it only applies to elements that are *not*
     * unique by description or id, so a stable one-off element never reaches it.
     */
    @Test
    fun `a uniquely described element is immune to its text changing`() {
        val before = keys(node(resourceId = "com.app:id/count", contentDesc = "Cart item count", text = "2"))
        val after = keys(node(resourceId = "com.app:id/count", contentDesc = "Cart item count", text = "3"))

        assertEquals(before, after)
    }

    // ---- row scoping --------------------------------------------------------

    /**
     * The collapse this exists to stop. Two products at the same price have price cells
     * identical in every attribute, and product images with no value at all — but each sits
     * in a row that says which product it is, one sibling away.
     */
    @Test
    fun `cells with a repeated value are identified by their row`() {
        val nodes = frame(productRow("Onesie", "$ 15.99"), productRow("T-Shirt", "$ 15.99"))
        val keys = keys(nodes)

        assertNotEquals(
            cellKey(nodes, keys, "Onesie", "priceTV"),
            cellKey(nodes, keys, "T-Shirt", "priceTV"),
            "same price, different rows — different elements",
        )
        assertNotEquals(
            cellKey(nodes, keys, "Onesie", "productIV"),
            cellKey(nodes, keys, "T-Shirt", "productIV"),
            "the product image has no value of its own at all",
        )
    }

    /** A row-scoped key has to survive the row moving up the screen. */
    @Test
    fun `a row-scoped key is the same in a later frame`() {
        val first = frame(productRow("Onesie", "$ 15.99"), productRow("T-Shirt", "$ 15.99"))
        val later = frame(productRow("T-Shirt", "$ 15.99"), productRow("Jacket", "$ 15.99"))
        val firstKeys = keys(first)
        val laterKeys = keys(later)

        assertEquals(
            cellKey(first, firstKeys, "T-Shirt", "priceTV"),
            cellKey(later, laterKeys, "T-Shirt", "priceTV"),
            "the T-Shirt row moved up a place; its price cell is still that cell",
        )
        assertNotEquals(
            cellKey(first, firstKeys, "Onesie", "priceTV"),
            cellKey(later, laterKeys, "Jacket", "priceTV"),
            "and the row scrolled into view is genuinely new",
        )
        assertEquals(laterKeys.size, laterKeys.toSet().size)
    }

    /**
     * Row scoping needs the row, not the list. The `RecyclerView` also contains the price
     * cell, but it contains one per product, so "the price cell of the list" identifies
     * nothing — climbing past the row would reintroduce the collapse in a subtler form.
     */
    @Test
    fun `row scoping stops at the row, not the list container`() {
        val nodes = frame(
            node(className = "androidx.recyclerview.widget.RecyclerView", resourceId = "com.app:id/productRV")
                .with(productRow("Onesie", "$ 15.99"), productRow("T-Shirt", "$ 15.99")),
        )

        val keys = keys(nodes)

        assertEquals(keys.size, keys.toSet().size, "every element of the frame is distinct")
    }

    /**
     * Two rows identical down to their text lend no identity to anything inside them, so
     * their cells fall back to occurrence order — the honest answer when nothing
     * distinguishes them.
     */
    @Test
    fun `identical rows fall back to occurrence order`() {
        val nodes = frame(productRow("Onesie", "$ 7.99"), productRow("Onesie", "$ 7.99"))

        val keys = keys(nodes)

        assertEquals(keys.size, keys.toSet().size, "distinct rows in the DB, even if only by position")
        assertTrue(keys.any { it.endsWith("#1") }, "and by position is what it comes down to")
    }

    // ---- refusals and stability --------------------------------------------

    /**
     * Nothing to be identified by: only an absolute XPath is left, and that encodes a
     * sibling index valid at one scroll offset. Ingest refuses to reconcile a blank key
     * rather than risk a duplicate row.
     */
    @Test
    fun `an element with no id, description or text has no identity`() {
        assertEquals(listOf(""), keys(node(className = "android.widget.ImageView")))
    }

    /** Genuinely indistinguishable siblings still must not collapse into one. */
    @Test
    fun `true duplicates fall back to occurrence order`() {
        val star = { node(className = "android.widget.ImageView", resourceId = "com.app:id/star", contentDesc = "star") }
        val keys = keys(star(), star(), star())

        assertEquals(3, keys.toSet().size)
        assertTrue(keys[0].endsWith("#0") && keys[2].endsWith("#2"))
    }

    /** Every key carries the format, so a derivation change is detectable rather than silent. */
    @Test
    fun `keys are stamped with the format version`() {
        val nodes = frame(productRow("Onesie", "$ 7.99"))
        assertTrue(keys(nodes).all { it.isBlank() || it.startsWith(ElementIdentity.FORMAT) })
    }

    /** Two captures of one screen must agree element for element. */
    @Test
    fun `a screen captured twice yields the same keys`() {
        val xml = requireNotNull(javaClass.classLoader.getResourceAsStream("login-screen.xml"))
            .readBytes().decodeToString()

        val first = ScreenCapture.buildManifest(xml, "login").elements.map { it.identityKey }
        val second = ScreenCapture.buildManifest(xml, "login").elements.map { it.identityKey }

        assertEquals(first, second)
        assertTrue(first.any { it.isNotBlank() }, "the fixture must produce at least one reconcilable element")
        assertNotEquals(1, first.toSet().size, "and they must not all be the same key")
    }
}
