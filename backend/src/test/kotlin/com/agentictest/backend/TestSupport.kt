package com.agentictest.backend

import com.agentictest.backend.db.AppDatabase
import com.agentictest.backend.naming.SnapshotIngestor
import com.agentictest.backend.planner.ClaudeClient
import com.agentictest.backend.planner.PlanPromptContext
import com.agentictest.backend.planner.PlannerService
import com.agentictest.backend.repo.BlobStore
import com.agentictest.backend.repo.RepositoryService
import com.agentictest.model.PlanStep
import java.nio.file.Files
import java.nio.file.Path

/** In-memory-ish test rig: a fresh temp-file SQLite DB + services with a scripted [FakeClaudeClient]. */
class TestRig {
    val dir: Path = Files.createTempDirectory("agentic-test")
    private val db: AppDatabase = AppDatabase.sqliteFile(dir.resolve("test.db").toString())
    val repo = RepositoryService(db.database)
    val blobStore = BlobStore(dir.resolve("blobs"))
    val fakeClaude = FakeClaudeClient()
    val planner = PlannerService(repo, fakeClaude, appJson, db.database)

    /** The ingestor is injectable so a test can plug in a namer that reports token usage. */
    fun services(ingestor: SnapshotIngestor = SnapshotIngestor(repo)) =
        ServerServices(repo, blobStore, planner, ingestor)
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
