package com.agentictest.crawler

import com.agentictest.model.CreateLocatorRequest
import com.agentictest.model.LocatorStrategy

/**
 * Answers "is this the same element I captured last time?" for the same screen captured
 * more than once — which is what lets ingest *add* elements a later capture revealed
 * without duplicating the ones already stored and curated.
 *
 * The key is the element's **best locator**, and that is the whole idea: two captures that
 * synthesize the same primary locator would resolve to the same thing on the device, so
 * they are the same element. Identity and locatability are one concept rather than two
 * that can disagree.
 *
 * Consequences worth knowing:
 *
 *  - The absolute XPath fallback is **excluded**. It encodes a sibling index that is only
 *    valid at the scroll offset it was captured at — a `RecyclerView` recycles rows, so
 *    the same XPath addresses a different row after a swipe. An element with nothing but
 *    an XPath therefore gets a **blank key**, and ingest refuses to reconcile it: it will
 *    not be added by a re-capture, because there is no way to tell it apart from a
 *    duplicate. Refusing is the conservative half of the trade — a missing element is a
 *    curation chore, a duplicated one silently splits a plan's grounding.
 *  - Preferring `resource-id`/`content-desc` over text is also what keeps *dynamic* text
 *    from minting a new identity every capture. A label whose only identity is its text
 *    genuinely does change identity when the text changes; nothing can fix that, and it
 *    is why the key mirrors [LocatorSynthesizer]'s preference order rather than hashing
 *    every attribute.
 *  - Two elements on one screen can share a best locator (two rows with the same text).
 *    They are disambiguated by occurrence in document order, which is stable for a
 *    re-capture of the same screen state and is the first thing to go wrong under
 *    scrolling — see the scope note in AGENTS.md.
 */
object ElementIdentity {

    /**
     * @param occurrences running count of each base key within the capture; the caller
     *   threads one map through the whole element list so repeats get 0, 1, 2, …
     */
    fun key(locators: List<CreateLocatorRequest>, occurrences: MutableMap<String, Int>): String {
        val best = locators
            .filter { it.strategy != LocatorStrategy.XPATH }
            .minByOrNull { it.priority }
            ?: return ""
        val base = "${best.strategy.name}:${best.value}"
        val ordinal = occurrences.merge(base, 1, Int::plus)!! - 1
        return "$base#$ordinal"
    }
}
