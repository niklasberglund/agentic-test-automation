package com.agentictest.backend.naming

import com.agentictest.backend.repo.RepositoryService
import com.agentictest.model.SnapshotManifest
import com.agentictest.model.SnapshotResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The one path into the repository for both capture routes — `crawl snapshot` and an
 * interactive device session — so a snapshot is named the same way whichever produced it.
 *
 * Naming happens *before* [RepositoryService.ingestSnapshot] and only for a fingerprint
 * that isn't already in the repository. Two reasons, both load-bearing:
 *
 *  - The dedup branch never re-ingests elements, so naming a re-capture would spend an
 *    API call on names that are thrown away — and would fight the curation the operator
 *    has done on that view since.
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
        val named = if (repo.findViewIdByFingerprint(appVersionId, manifest.fingerprint) != null) {
            NamedManifest(manifest)
        } else {
            // Blocking HTTP behind a suspend boundary, like every other outbound call here.
            // The catch is belt-and-braces over ElementNamer's total contract: a capture is
            // the expensive half and must not be lost to a naming failure, whichever
            // implementation is plugged in.
            withContext(Dispatchers.IO) {
                runCatching { namer.name(manifest, screenshotPng) }
                    .onFailure { log.warn("element naming failed, ingesting unnamed: {}", it.message) }
                    .getOrDefault(NamedManifest(manifest))
            }
        }
        // The token cost rides back on the capture response so the operator sees what the
        // click they just made cost, at the moment they made it. Null on both no-call
        // paths above — a dedup and a namer that never reached the model.
        return repo.ingestSnapshot(appVersionId, named.manifest, screenshotBlob, pageSourceBlob)
            .copy(tokenUsage = named.usage)
    }
}
