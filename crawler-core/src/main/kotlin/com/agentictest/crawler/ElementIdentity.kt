package com.agentictest.crawler

import java.security.MessageDigest
import java.util.IdentityHashMap

/**
 * Answers "is this the same element I captured last time?" for the same screen captured
 * more than once — which is what lets ingest *add* elements a later capture revealed
 * without duplicating the ones already stored and curated.
 *
 * The rule is **the most distinguishing evidence available, preferring what is stable**:
 *
 *  1. A `content-desc` that occurs **once on this screen** — the app author's own name for
 *     one specific thing ("View cart"), and free of text that changes under it.
 *  2. Failing that, a `resource-id` that occurs once.
 *  3. Failing both, the composite of class + `resource-id` + `content-desc` + **text**,
 *     when *that* occurs once. Android list adapters give every row the same id and
 *     description and vary only the text, so on a catalog screen this is what tells one
 *     product title from another. A repeated `content-desc` is a **class** label, not an
 *     identity.
 *  4. Failing even that, the element is identified **by the row it sits in** — see
 *     [rowScopedKey]. This is the case of a cell whose own value repeats: a price of
 *     `$ 15.99` that a dozen products share, or a product image with
 *     `content-desc="Product Image"` and no text at all.
 *  5. Only when none of that separates two elements do they fall back to occurrence order.
 *
 * Step 4 is what stops distinct elements **collapsing** onto one stored row. The ordinal in
 * step 5 counts within a frame and restarts every frame, so two different `$ 15.99` cells
 * seen in different frames mint the same key and the second is discarded as already-stored.
 * Measured on a real catalog before step 4 existed: 24 product titles captured (text
 * distinguishes them) but only 14 of the prices and 6 of the 24 product images.
 *
 * An element with no id, description or text at all gets a **blank key**. Ingest refuses to
 * reconcile those rather than risk a duplicate, since the only thing left is an absolute
 * XPath, which encodes a sibling index valid at one scroll offset and addresses a different
 * row at any other. A missing element is a curation chore; a duplicated one silently splits
 * a plan's grounding.
 *
 * ### Changing any of this is a breaking change
 *
 * A key is stored on the element row and compared against what the next capture derives, so
 * a view captured under one derivation cannot be reconciled against another — every element
 * would look new and the view would double. [FORMAT] is stamped on every key for exactly
 * that reason: the backend treats a view whose keys all carry an older format as it treats
 * a view captured before keys existed, and leaves it on the blobs-only path. Bump [FORMAT]
 * whenever the derivation changes.
 */
object ElementIdentity {

    /** Stamped on every key. Bump when the derivation below changes — see the class note. */
    const val FORMAT = "k2:"

    /**
     * Everything about one captured frame that identity depends on: how often each value
     * occurs, and the shape of the tree, which is what row scoping walks.
     *
     * Built over *every* parsed node, not just the interesting ones — whether a
     * `content-desc` names one element or labels a class of them is a fact about the
     * screen, and a suppressed label is still part of the screen.
     */
    class FrameCounts(private val nodes: List<UiNode>) {
        private val descs = nodes.filter { it.contentDesc.isNotBlank() }.groupingBy { it.contentDesc }.eachCount()
        private val ids = nodes.filter { it.resourceId.isNotBlank() }.groupingBy { it.resourceId }.eachCount()
        private val composites = nodes.groupingBy { it.composite }.eachCount()

        /** Document-order position, by reference: two identical siblings are equal by value. */
        private val positions = IdentityHashMap<UiNode, Int>().apply {
            nodes.forEachIndexed { index, node -> put(node, index) }
        }

        private val signatures = HashMap<Int, String>()
        private val signatureCounts: Map<String, Int> by lazy {
            nodes.indices.groupingBy { signature(it) }.eachCount()
        }

        fun descIsUnique(value: String) = descs[value] == 1
        fun idIsUnique(value: String) = ids[value] == 1
        fun compositeIsUnique(node: UiNode) = composites[node.composite] == 1

        /**
         * The end of [index]'s subtree in document order. The parser walks depth-first, so a
         * node's descendants are exactly the following nodes deeper than it.
         */
        private fun subtreeEnd(index: Int): Int {
            val depth = nodes[index].depth
            var end = index + 1
            while (end < nodes.size && nodes[end].depth > depth) end++
            return end
        }

        /**
         * What the subtree at [index] *says*: the text of everything under it, plus any
         * `content-desc` distinctive enough to name something. This is a row's identity — for
         * a product cell, its title and price, which stay the same however far the list has
         * been scrolled.
         */
        fun signature(index: Int): String = signatures.getOrPut(index) {
            (index until subtreeEnd(index)).asSequence()
                .flatMap { i ->
                    val node = nodes[i]
                    sequenceOf(
                        node.text.takeIf { it.isNotBlank() },
                        node.contentDesc.takeIf { it.isNotBlank() && descIsUnique(it) },
                    )
                }
                .filterNotNull()
                .joinToString("")
        }

        fun signatureIsUnique(index: Int) = signatureCounts[signature(index)] == 1

        /** How many nodes in [index]'s subtree play the same role as [role]. */
        fun roleCount(index: Int, role: String): Int =
            (index until subtreeEnd(index)).count { nodes[it].role == role }

        fun positionOf(node: UiNode): Int? = positions[node]
    }

    /**
     * @param occurrences running count of each base key within the capture; the caller
     *   threads one map through the whole element list so repeats get 0, 1, 2, …
     */
    fun key(node: UiNode, counts: FrameCounts, occurrences: MutableMap<String, Int>): String {
        val base = when {
            node.contentDesc.isNotBlank() && counts.descIsUnique(node.contentDesc) -> "desc:${node.contentDesc}"
            node.resourceId.isNotBlank() && counts.idIsUnique(node.resourceId) -> "id:${node.resourceId}"
            node.resourceId.isBlank() && node.contentDesc.isBlank() && node.text.isBlank() -> return ""
            counts.compositeIsUnique(node) -> "n:${node.composite}"
            else -> rowScopedKey(node, counts) ?: "n:${node.composite}"
        }
        val ordinal = occurrences.merge(base, 1, Int::plus)!! - 1
        return "$FORMAT$base#$ordinal"
    }

    /**
     * Identify an element that is indistinguishable on its own by **the row it belongs to**:
     * not "the fifth thing with content-desc `Product Image`" but "the image of the row
     * that says *Sauce Labs Onesie, $ 7.99*".
     *
     * The distinguishing information is a sibling away — the cell has no unique value, but
     * the row it sits in does. So walk up from the element and take the first ancestor that
     * satisfies both:
     *
     *  - **it contains exactly one element in this element's role** (class + id +
     *    description). Without this the walk would climb straight past the row to the
     *    `RecyclerView`, whose subtree holds two dozen price cells and for which "the price
     *    cell" means nothing. It is what makes the chosen ancestor *the row*.
     *  - **its signature is unique on the screen.** An ancestor that cannot be told from
     *    another ancestor cannot lend its identity to anything.
     *
     * Returns null when no ancestor qualifies — two rows genuinely identical down to their
     * text — and the caller falls back to the composite plus an ordinal, which is the honest
     * answer for elements nothing distinguishes.
     *
     * The signature is hashed because it is unbounded (a long row carries a lot of text) and
     * the key has a column to fit in; nothing reads it back.
     */
    private fun rowScopedKey(node: UiNode, counts: FrameCounts): String? {
        val role = node.role
        var ancestor = node.parent
        while (ancestor != null) {
            val index = counts.positionOf(ancestor) ?: return null
            if (counts.roleCount(index, role) == 1 && counts.signatureIsUnique(index)) {
                return "row:${digest(counts.signature(index))}|$role"
            }
            ancestor = ancestor.parent
        }
        return null
    }

    /** Class + id + description: what an element *is* within its row, with its value left out. */
    private val UiNode.role: String get() = "$className|$resourceId|$contentDesc"

    /** [role] plus the value, which is what distinguishes one row's cell from another's. */
    private val UiNode.composite: String get() = "$role|$text"

    private fun digest(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .take(6).joinToString("") { "%02x".format(it) }
}
