package com.agentictest.backend

import com.agentictest.backend.naming.ElementNamer
import com.agentictest.backend.naming.NamedManifest
import com.agentictest.backend.naming.SnapshotIngestor
import com.agentictest.crawler.ElementIdentity
import com.agentictest.model.CreateLocatorRequest
import com.agentictest.model.ElementKind
import com.agentictest.model.LocatorStrategy
import com.agentictest.model.SnapshotElement
import com.agentictest.model.SnapshotManifest
import com.agentictest.model.TokenUsage
import com.agentictest.model.UpdateViewRequest
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Covers the naming pass with a fake namer — the real one needs an API key and a network,
 * neither of which belongs in CI.
 */
class SnapshotIngestorTest {

    private fun manifest(fp: String, vararg extra: String) = SnapshotManifest(
        fingerprint = fp,
        suggestedSlug = "screen",
        elements = listOf(element("EditText", "user"), element("Button: Sign in", "btn")) +
            extra.map { element("TextView", it) },
    )

    /** Identity keys as `ElementIdentity` emits them — what a re-capture reconciles on. */
    private fun element(description: String, resourceId: String) = SnapshotElement(
        description = description,
        kind = ElementKind.BUTTON,
        boundingBox = null,
        locators = listOf(CreateLocatorRequest(LocatorStrategy.RESOURCE_ID, resourceId, 0)),
        identityKey = "${ElementIdentity.FORMAT}id:$resourceId#0",
    )

    /** Counts calls as well as recording them: naming is billed per call. */
    private class RecordingNamer(
        private val slugs: List<String>,
        private val usage: TokenUsage? = TokenUsage(inputTokens = 1200, outputTokens = 340),
    ) : ElementNamer {
        var calls = 0
            private set

        /** What each call was actually asked to name — a re-capture must be handed a subset. */
        val named = mutableListOf<List<String>>()

        override fun name(manifest: SnapshotManifest, screenshotPng: ByteArray?): NamedManifest {
            calls++
            named += manifest.elements.map { it.identityKey }
            return NamedManifest(
                manifest.copy(
                    viewDescription = "the sign-in screen",
                    elements = manifest.elements.mapIndexed { index, element ->
                        element.copy(slug = slugs.getOrElse(index) { "" })
                    },
                ),
                usage,
            )
        }
    }

    @Test
    fun `proposed names land on the ingested view`() = runBlocking {
        val rig = TestRig()
        val version = rig.repo.createVersion(rig.repo.createApp("demo", "android").id, "1.0")
        val ingestor = SnapshotIngestor(rig.repo, RecordingNamer(listOf("username_field", "sign_in_button")))

        val result = ingestor.ingest(version.id, manifest("fp-1"), null, null, null)

        assertEquals(
            listOf("sign_in_button", "username_field"),
            rig.repo.listElements(result.viewId).map { it.slug }.sorted(),
        )
        assertEquals("the sign-in screen", rig.repo.getView(result.viewId).description)
    }

    /** A name the model reuses must not collide — the slug is half of a plan's element ref. */
    @Test
    fun `colliding proposals are suffixed rather than dropped`() = runBlocking {
        val rig = TestRig()
        val version = rig.repo.createVersion(rig.repo.createApp("demo", "android").id, "1.0")
        val ingestor = SnapshotIngestor(rig.repo, RecordingNamer(listOf("continue_button", "continue_button")))

        val result = ingestor.ingest(version.id, manifest("fp-1"), null, null, null)

        assertEquals(
            listOf("continue_button", "continue_button_2"),
            rig.repo.listElements(result.viewId).map { it.slug }.sorted(),
        )
    }

    /** A blank proposal is not a name — the crawler's positional fallback stands. */
    @Test
    fun `unnamed elements fall back to element_N`() = runBlocking {
        val rig = TestRig()
        val version = rig.repo.createVersion(rig.repo.createApp("demo", "android").id, "1.0")
        val ingestor = SnapshotIngestor(rig.repo, RecordingNamer(listOf("username_field")))

        val result = ingestor.ingest(version.id, manifest("fp-1"), null, null, null)

        assertEquals(
            listOf("element_2", "username_field"),
            rig.repo.listElements(result.viewId).map { it.slug }.sorted(),
        )
    }

    /**
     * The economics of the whole feature: ingest leaves the elements it already has alone,
     * so naming a re-capture that revealed nothing would buy names that are discarded on
     * arrival — and would fight whatever curation has happened on that view since.
     */
    @Test
    fun `re-capturing a known screen with nothing new does not call the namer`() = runBlocking {
        val rig = TestRig()
        val version = rig.repo.createVersion(rig.repo.createApp("demo", "android").id, "1.0")
        val namer = RecordingNamer(listOf("username_field", "sign_in_button"))
        val ingestor = SnapshotIngestor(rig.repo, namer)

        val first = ingestor.ingest(version.id, manifest("fp-1"), null, null, null)
        val second = ingestor.ingest(version.id, manifest("fp-1"), null, null, null)

        assertTrue(first.created)
        assertEquals(first.viewId, second.viewId)
        assertEquals(0, second.elementsAdded)
        assertEquals(1, namer.calls, "a re-capture that reveals nothing must skip naming entirely")
    }

    /**
     * The same economics from the other side: a re-capture that *does* reveal something
     * pays for exactly what it adds. Naming the whole manifest again would spend tokens
     * proposing names for elements ingest is about to leave untouched.
     */
    @Test
    fun `a re-capture names the elements it adds, and only those`() = runBlocking {
        val rig = TestRig()
        val version = rig.repo.createVersion(rig.repo.createApp("demo", "android").id, "1.0")
        val namer = RecordingNamer(listOf("username_field", "sign_in_button"))
        val ingestor = SnapshotIngestor(rig.repo, namer)

        val first = ingestor.ingest(version.id, manifest("fp-1"), null, null, null)
        val second = ingestor.ingest(version.id, manifest("fp-1", "promo"), null, null, null)

        assertEquals(1, second.elementsAdded)
        assertEquals(2, namer.calls)
        assertEquals(listOf("${ElementIdentity.FORMAT}id:promo#0"), namer.named[1], "only the new element goes to the model")
        // The curated names from the first capture survive, and the new row is named by
        // the second call's first slot.
        assertEquals(
            listOf("sign_in_button", "username_field", "username_field_2"),
            rig.repo.listElements(first.viewId).map { it.slug }.sorted(),
        )
    }

    /**
     * A re-capture that spends tokens has to report them, or the operator is billed for a
     * call they cannot see. This is the case that used to be impossible.
     */
    @Test
    fun `a re-capture that adds elements reports what naming them cost`() = runBlocking {
        val rig = TestRig()
        val version = rig.repo.createVersion(rig.repo.createApp("demo", "android").id, "1.0")
        val ingestor = SnapshotIngestor(rig.repo, RecordingNamer(listOf("username_field", "sign_in_button")))

        ingestor.ingest(version.id, manifest("fp-1"), null, null, null)
        val second = ingestor.ingest(version.id, manifest("fp-1", "promo"), null, null, null)

        assertEquals(TokenUsage(inputTokens = 1200, outputTokens = 340), second.tokenUsage)
    }

    /**
     * The view description belongs to the capture that saw the whole screen — or to the
     * operator who wrote it. A namer looking at a one-element subset must not overwrite it.
     */
    @Test
    fun `a re-capture does not rewrite the view description`() = runBlocking {
        val rig = TestRig()
        val version = rig.repo.createVersion(rig.repo.createApp("demo", "android").id, "1.0")
        val ingestor = SnapshotIngestor(rig.repo, RecordingNamer(listOf("username_field", "sign_in_button")))

        val first = ingestor.ingest(version.id, manifest("fp-1"), null, null, null)
        rig.repo.updateView(first.viewId, UpdateViewRequest(description = "hand-written by the operator"))
        ingestor.ingest(version.id, manifest("fp-1", "promo"), null, null, null)

        assertEquals("hand-written by the operator", rig.repo.getView(first.viewId).description)
    }

    /**
     * The capture response is where the web UI learns what the click cost — it raises a
     * toast from this field. A dedup spends nothing, and reporting a number there would
     * bill the operator for a call that never happened.
     */
    @Test
    fun `token usage rides back on the capture that spent it, and only that one`() = runBlocking {
        val rig = TestRig()
        val version = rig.repo.createVersion(rig.repo.createApp("demo", "android").id, "1.0")
        val ingestor = SnapshotIngestor(rig.repo, RecordingNamer(listOf("username_field", "sign_in_button")))

        val first = ingestor.ingest(version.id, manifest("fp-1"), null, null, null)
        val second = ingestor.ingest(version.id, manifest("fp-1"), null, null, null)

        assertEquals(TokenUsage(inputTokens = 1200, outputTokens = 340), first.tokenUsage)
        assertNull(second.tokenUsage, "a deduped re-capture never reaches the model")
    }

    /** Without an API key the namer is NOOP: a capture still lands, and cost nothing to report. */
    @Test
    fun `a namer that never calls the model reports no usage`() = runBlocking {
        val rig = TestRig()
        val version = rig.repo.createVersion(rig.repo.createApp("demo", "android").id, "1.0")
        val ingestor = SnapshotIngestor(rig.repo, ElementNamer.NOOP)

        val result = ingestor.ingest(version.id, manifest("fp-1"), null, null, null)

        assertTrue(result.created)
        assertNull(result.tokenUsage)
    }

    /** Naming is a convenience on top of a capture that already worked; it must not lose it. */
    @Test
    fun `a failing namer does not fail the capture`() = runBlocking {
        val rig = TestRig()
        val version = rig.repo.createVersion(rig.repo.createApp("demo", "android").id, "1.0")
        // The real namer catches its own failures; this pins that a namer which doesn't
        // still can't take the snapshot down with it.
        val ingestor = SnapshotIngestor(rig.repo) { _, _ -> error("no API key, or the network is down") }

        val result = ingestor.ingest(version.id, manifest("fp-1"), null, null, null)

        assertTrue(result.created)
        assertEquals(listOf("element_1", "element_2"), rig.repo.listElements(result.viewId).map { it.slug }.sorted())
    }
}
