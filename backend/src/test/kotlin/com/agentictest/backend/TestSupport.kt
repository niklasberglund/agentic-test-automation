package com.agentictest.backend

import com.agentictest.backend.db.AppDatabase
import com.agentictest.backend.db.Elements
import com.agentictest.backend.db.Plans
import com.agentictest.backend.naming.SnapshotIngestor
import com.agentictest.backend.planner.ClaudeClient
import com.agentictest.backend.planner.PlanPromptContext
import com.agentictest.backend.planner.PlannerService
import com.agentictest.backend.repo.BlobStore
import com.agentictest.backend.repo.RepositoryService
import com.agentictest.model.PlanStep
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import java.nio.file.Files
import java.nio.file.Path

/** In-memory-ish test rig: a fresh temp-file SQLite DB + services with a scripted [FakeClaudeClient]. */
class TestRig {
    val dir: Path = Files.createTempDirectory("agentic-test")
    val db: AppDatabase = AppDatabase.sqliteFile(dir.resolve("test.db").toString())
    val repo = RepositoryService(db.database)
    val blobStore = BlobStore(dir.resolve("blobs"))
    val fakeClaude = FakeClaudeClient()
    val planner = PlannerService(repo, fakeClaude, appJson, db.database)

    /** The ingestor is injectable so a test can plug in a namer that reports token usage. */
    fun services(ingestor: SnapshotIngestor = SnapshotIngestor(repo)) =
        ServerServices(repo, blobStore, planner, ingestor)

    /** Reproduces what `V2__deterministic_plans.sql` leaves on a plan stored before it ran. */
    fun blankDependencyFingerprint(planId: String) = transaction(db.database) {
        Plans.update({ Plans.id eq planId }) { it[dependencyFingerprint] = "" }
    }

    /** Likewise for `V4__additive_ingest.sql`: a view whose elements predate identity keys. */
    fun clearIdentityKeys(viewId: String) = transaction(db.database) {
        Elements.update({ Elements.viewId eq viewId }) { it[identityKey] = null }
    }

    /**
     * A view captured under an **older derivation** of the identity key. Not the same as no
     * key at all, and it has to be treated the same way: the stored keys are well-formed but
     * nothing a capture derives now can match them.
     */
    fun stampOldFormatIdentityKeys(viewId: String) = transaction(db.database) {
        Elements.update({ Elements.viewId eq viewId }) { it[identityKey] = "k1:legacy#0" }
    }
}

/** Deterministic, scriptable stand-in for the Anthropic call. */
class FakeClaudeClient(override val model: String = "fake-model") : ClaudeClient {
    private val responses = ArrayDeque<List<PlanStep>>()
    var callCount = 0
        private set
    val lastContexts = mutableListOf<PlanPromptContext>()

    fun enqueue(vararg steps: List<PlanStep>) {
        steps.forEach { responses.addLast(it) }
    }

    override fun generateSteps(context: PlanPromptContext): List<PlanStep> {
        callCount++
        lastContexts += context
        return responses.removeFirstOrNull() ?: error("FakeClaudeClient: no scripted response (call #$callCount)")
    }
}
