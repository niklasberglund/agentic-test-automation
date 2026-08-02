package com.agentictest.backend

import com.agentictest.backend.db.AppDatabase
import com.agentictest.backend.db.Elements
import com.agentictest.backend.db.Plans
import com.agentictest.backend.llm.ModelSettingsService
import com.agentictest.backend.naming.SnapshotIngestor
import com.agentictest.backend.planner.PlannerModelClient
import com.agentictest.backend.planner.PlanPromptContext
import com.agentictest.backend.planner.PlannerService
import com.agentictest.backend.repo.BlobStore
import com.agentictest.backend.repo.RepositoryService
import com.agentictest.backend.run.LaunchService
import com.agentictest.backend.run.SuiteLauncher
import com.agentictest.model.PlanStep
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import java.nio.file.Files
import java.nio.file.Path

/** In-memory-ish test rig: a fresh temp-file SQLite DB + services with a scripted [FakePlannerClient]. */
class TestRig {
    val dir: Path = Files.createTempDirectory("agentic-test")
    val db: AppDatabase = AppDatabase.sqliteFile(dir.resolve("test.db").toString())
    val repo = RepositoryService(db.database)
    val blobStore = BlobStore(dir.resolve("blobs"))
    val fakePlanner = FakePlannerClient()
    val planner = PlannerService(repo, fakePlanner, appJson, db.database)
    val modelSettings = ModelSettingsService(db.database)

    /** The ingestor is injectable so a test can plug in a namer that reports token usage. */
    fun services(ingestor: SnapshotIngestor = SnapshotIngestor(repo)) =
        ServerServices(repo, blobStore, planner, modelSettings, ingestor)

    /**
     * Launches over a suite that is a shell script. The point of a launch is the row, the
     * numbering and the runs that attach to it; which process produced them is exactly the part
     * that should not need Gradle and a device in CI.
     */
    fun launches(vararg script: String = arrayOf("true")) = LaunchService(
        db.database,
        repo,
        planner,
        SuiteLauncher(
            projectDir = dir,
            commandBuilder = { listOf("/bin/sh", "-c", script.joinToString("; ")) },
        ),
    )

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

/** Deterministic, scriptable stand-in for the planning call. */
class FakePlannerClient(override val model: String = "fake-model") : PlannerModelClient {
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
        return responses.removeFirstOrNull() ?: error("FakePlannerClient: no scripted response (call #$callCount)")
    }
}
