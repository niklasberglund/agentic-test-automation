package com.agentictest.backend

import com.agentictest.backend.naming.ElementNamer
import com.agentictest.backend.naming.NamedManifest
import com.agentictest.backend.naming.SnapshotIngestor
import com.agentictest.model.CreateLocatorRequest
import com.agentictest.model.ElementKind
import com.agentictest.model.LocatorStrategy
import com.agentictest.model.SnapshotElement
import com.agentictest.model.SnapshotManifest
import com.agentictest.model.TokenUsage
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

    private fun manifest(fp: String) = SnapshotManifest(
        fingerprint = fp,
        suggestedSlug = "screen",
        elements = listOf(
            SnapshotElement("EditText", ElementKind.INPUT, null, listOf(CreateLocatorRequest(LocatorStrategy.RESOURCE_ID, "user", 0))),
            SnapshotElement("Button: Sign in", ElementKind.BUTTON, null, listOf(CreateLocatorRequest(LocatorStrategy.RESOURCE_ID, "btn", 0))),
        ),
    )

    /** Counts calls as well as recording them: naming is billed per call. */
    private class RecordingNamer(
        private val slugs: List<String>,
        private val usage: TokenUsage? = TokenUsage(inputTokens = 1200, outputTokens = 340),
    ) : ElementNamer {
        var calls = 0
            private set

        override fun name(manifest: SnapshotManifest, screenshotPng: ByteArray?): NamedManifest {
            calls++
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
     * The economics of the whole feature: `ingestSnapshot`'s dedup branch never re-ingests
     * elements, so naming a re-capture would buy names that are immediately discarded —
     * and would fight whatever curation has happened on that view since.
     */
    @Test
    fun `re-capturing a known screen does not call the namer`() = runBlocking {
        val rig = TestRig()
        val version = rig.repo.createVersion(rig.repo.createApp("demo", "android").id, "1.0")
        val namer = RecordingNamer(listOf("username_field", "sign_in_button"))
        val ingestor = SnapshotIngestor(rig.repo, namer)

        val first = ingestor.ingest(version.id, manifest("fp-1"), null, null, null)
        val second = ingestor.ingest(version.id, manifest("fp-1"), null, null, null)

        assertTrue(first.created)
        assertEquals(first.viewId, second.viewId)
        assertEquals(1, namer.calls, "the dedup branch must skip naming entirely")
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
