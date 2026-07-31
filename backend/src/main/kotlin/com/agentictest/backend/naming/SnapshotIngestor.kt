package com.agentictest.backend.naming

import com.agentictest.backend.repo.RepositoryService
import com.agentictest.model.SnapshotElement
import com.agentictest.model.SnapshotManifest
import com.agentictest.model.SnapshotResult
import com.agentictest.model.TokenUsage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The one path into the repository for both capture routes — `crawl snapshot` and an
 * interactive device session — so a snapshot is named the same way whichever produced it.
 *
 * Naming happens *before* [RepositoryService.ingestSnapshot] and only for the elements
 * that ingest is actually going to write: all of them for a new fingerprint, and on a
 * re-capture only the ones the view has never seen. Two reasons, both load-bearing:
 *
 *  - Anything else spends an API call on names that are discarded on arrival — the dedup
 *    branch leaves stored elements alone, so a name proposed for one would be thrown away,
 *    and would be fighting the curation the operator has done on that view since.
 *  - Naming can't happen *inside* `ingestSnapshot`, which runs in a SQLite transaction.
 *    Holding the write lock across a multi-second HTTP call would stall every other write.
 */
class SnapshotIngestor(
    private val repo: RepositoryService,
    private val namer: ElementNamer = ElementNamer.NOOP,
) {
    private val log = org.slf4j.LoggerFactory.getLogger(javaClass)

    suspend fun ingest(
        appVersionId: String,
        manifest: SnapshotManifest,
        screenshotPng: ByteArray?,
        screenshotBlob: String?,
        pageSourceBlob: String?,
    ): SnapshotResult {
        val named = nameWhatWillBeWritten(appVersionId, manifest, screenshotPng)
        // The token cost rides back on the capture response so the operator sees what the
        // click they just made cost, at the moment they made it. Null whenever no model was
        // reached — a re-capture that revealed nothing, or a namer that failed and fell back.
        return repo.ingestSnapshot(appVersionId, named.manifest, screenshotBlob, pageSourceBlob)
            .copy(tokenUsage = named.usage)
    }

    /**
     * A later frame of a scrolling capture: named and merged into the view the first frame
     * landed in, rather than routed by fingerprint. Returns null when the frame has left
     * the screen — see [RepositoryService.mergeIntoView].
     *
     * Naming runs *before* the overlap guard, which means a frame that turns out to be a
     * different screen can cost one wasted call. The alternative is a second round-trip to
     * the repository per frame to check overlap first, on every frame, to save a call on
     * the rare frame that is about to end the loop anyway. It also cannot be waved away by
     * merging first and naming after: ingest is what decides which elements are new, and
     * by the time it has decided, it has already written them unnamed.
     */
    suspend fun mergeFrame(viewId: String, manifest: SnapshotManifest, screenshotPng: ByteArray?): MergedFrame? {
        val unseen = repo.unseenIdentityKeys(viewId, manifest.elements.map { it.identityKey })
        val named = if (unseen.isEmpty()) {
            NamedManifest(manifest)
        } else {
            val newElements = manifest.elements.filter { it.identityKey in unseen }
            val result = name(manifest.copy(elements = newElements), screenshotPng)
            NamedManifest(manifest.mergeNames(result.manifest.elements), result.usage)
        }
        val added = repo.mergeIntoView(viewId, named.manifest.elements) ?: return null
        return MergedFrame(added, named.usage)
    }

    data class MergedFrame(val elementsAdded: Int, val usage: TokenUsage?)

    private suspend fun nameWhatWillBeWritten(
        appVersionId: String,
        manifest: SnapshotManifest,
        screenshotPng: ByteArray?,
    ): NamedManifest {
        val viewId = repo.findViewIdByFingerprint(appVersionId, manifest.fingerprint)
            ?: return name(manifest, screenshotPng)

        // A known screen: ask the repository which of these it has never seen, and name a
        // manifest of exactly those. The common case is none, and costs nothing.
        val unseen = repo.unseenIdentityKeys(viewId, manifest.elements.map { it.identityKey })
        if (unseen.isEmpty()) return NamedManifest(manifest)

        val newElements = manifest.elements.filter { it.identityKey in unseen }
        log.info("re-capture of view {} revealed {} new element(s); naming those", viewId, newElements.size)
        val named = name(manifest.copy(elements = newElements), screenshotPng)
        return NamedManifest(manifest.mergeNames(named.manifest.elements), named.usage)
    }

    /**
     * Blocking HTTP behind a suspend boundary, like every other outbound call here. The
     * catch is belt-and-braces over [ElementNamer]'s total contract: a capture is the
     * expensive half and must not be lost to a naming failure, whichever implementation is
     * plugged in.
     */
    private suspend fun name(manifest: SnapshotManifest, screenshotPng: ByteArray?): NamedManifest =
        withContext(Dispatchers.IO) {
            runCatching { namer.name(manifest, screenshotPng) }
                .onFailure { log.warn("element naming failed, ingesting unnamed: {}", it.message) }
                .getOrDefault(NamedManifest(manifest))
        }

    /**
     * Folds names proposed for a subset back onto the full manifest, matched by identity
     * key rather than position — the sub-manifest handed to the namer is a filtered list,
     * so its indices mean nothing here.
     *
     * The full manifest is what goes to ingest, because the elements left unnamed are the
     * ones already stored: ingest matches them by identity key and leaves them untouched,
     * names included. Whatever this puts on them is never read.
     *
     * The view description is deliberately dropped: the model only saw a fraction of the
     * screen, and the view already has a description that was written when it did see all
     * of it — or one the operator wrote by hand.
     */
    private fun SnapshotManifest.mergeNames(named: List<SnapshotElement>): SnapshotManifest {
        val byKey = named.filter { it.identityKey.isNotBlank() }.associateBy { it.identityKey }
        return copy(elements = elements.map { byKey[it.identityKey] ?: it })
    }
}
