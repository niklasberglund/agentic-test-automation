package com.agentictest.backend.run

import com.agentictest.backend.db.Launches
import com.agentictest.backend.planner.PlannerService
import com.agentictest.backend.repo.NotFoundException
import com.agentictest.backend.repo.RepositoryService
import com.agentictest.model.ExecutionRunSummaryDto
import com.agentictest.model.LaunchDetailDto
import com.agentictest.model.LaunchState
import com.agentictest.model.LaunchSummaryDto
import com.agentictest.model.RunStatus
import com.agentictest.model.StartLaunchRequest
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import org.slf4j.LoggerFactory
import java.util.UUID

/**
 * Launches: creating them, numbering them, and reading them back with their runs.
 *
 * A launch row exists **before** the first test rather than after the last, so a suite that is
 * still running is visible while it runs — which is the entire point of pressing a button and
 * watching. It also means a launch can end with no runs at all, and that has to read as a real
 * outcome rather than as a spinner: `LaunchState` plus the output tail are what say so.
 *
 * The verdict is never stored. `passed`/`failed` are counted from the runs on every read, so
 * there is no second copy of the truth to fall out of step with the first.
 */
class LaunchService(
    private val db: Database,
    private val repo: RepositoryService,
    private val planner: PlannerService,
    private val launcher: SuiteLauncher,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * Starts the suite for an app version.
     *
     * The order matters: guards first, then the row, then the process. A row without a process is
     * recoverable (it records its own failure); a process without a row is a suite reporting runs
     * against a launch id nothing knows about.
     */
    fun start(request: StartLaunchRequest, deviceBusy: () -> String?): LaunchSummaryDto {
        val version = repo.getVersion(request.appVersionId)
        val app = repo.getApp(version.appId)

        // One device, and the backend's own Appium session is the other claimant on it. Letting
        // both through means the operator's next capture and the suite fight over the phone, and
        // whichever loses reports something that never happened.
        deviceBusy()?.let {
            throw ConflictException(
                "a device session is open ($it) — end it before starting a suite, they share one device",
            )
        }
        launcher.runningLaunchId()?.let {
            throw ConflictException("test run $it is still running — stop it before starting another")
        }

        val id = "launch_" + UUID.randomUUID().toString().replace("-", "").take(16)
        val tags = request.tags?.trim()?.takeIf { it.isNotEmpty() }
        val startedAt = System.currentTimeMillis()
        val sequence = tx {
            // Per app version, and minted here rather than by the client: two machines both
            // claiming #42 is the failure numbering exists to prevent.
            val next = (
                Launches.selectAll()
                    .where { Launches.appVersionId eq request.appVersionId }
                    .maxOfOrNull { it[Launches.sequence] } ?: 0
                ) + 1
            Launches.insert {
                it[Launches.id] = id
                it[appVersionId] = request.appVersionId
                it[Launches.sequence] = next
                it[Launches.startedAt] = startedAt
                it[tagSelection] = tags
            }
            next
        }

        val command = try {
            launcher.start(id, app.name, version.label, tags) { code -> recordExit(id, code) }
        } catch (e: Exception) {
            // The row stays, carrying why. A launch that vanished on failure would leave the
            // operator with a button that did nothing and no way to find out what.
            recordFailure(id, e.message ?: e.toString())
            throw e
        }
        tx { Launches.update({ Launches.id eq id }) { it[trigger] = command.take(256) } }
        log.info("launch {} (#{}) started for {}/{}", id, sequence, app.name, version.label)
        return get(id)
    }

    /** Kills the suite. The launch keeps its row and reads as exited, because it did. */
    fun stop(id: String): LaunchSummaryDto {
        get(id)
        launcher.stop(id)
        return get(id)
    }

    fun list(appVersionId: String?, limit: Int = 50): List<LaunchSummaryDto> = tx {
        val query = if (appVersionId == null) Launches.selectAll()
        else Launches.selectAll().where { Launches.appVersionId eq appVersionId }
        val rows = query.orderBy(Launches.startedAt to SortOrder.DESC).limit(limit).toList()
        val runs = planner.listRuns().groupBy { it.launchId }
        rows.map { it.toSummary(runs[it[Launches.id]].orEmpty()) }
    }

    fun get(id: String): LaunchSummaryDto {
        val row = tx {
            Launches.selectAll().where { Launches.id eq id }.firstOrNull()
                ?: throw NotFoundException("launch $id not found")
        }
        return row.toSummary(planner.listRuns(launchId = id))
    }

    fun detail(id: String): LaunchDetailDto {
        val runs = planner.listRuns(launchId = id)
        val row = tx {
            Launches.selectAll().where { Launches.id eq id }.firstOrNull()
                ?: throw NotFoundException("launch $id not found")
        }
        return LaunchDetailDto(
            launch = row.toSummary(runs),
            runs = runs,
            outputTail = launcher.outputTail(id),
        )
    }

    /**
     * A launch left running when the backend went down can never finish, because the thing that
     * would have noticed is gone. Closing it at startup keeps "running" meaning what it says
     * rather than accumulating rows that are permanently, wrongly live.
     */
    fun closeOrphans() {
        val closed = tx {
            Launches.update({ Launches.finishedAt.isNull() and Launches.failure.isNull() }) {
                it[finishedAt] = System.currentTimeMillis()
                it[failure] = "the backend stopped while this test run was running; its outcome is unknown"
            }
        }
        if (closed > 0) log.info("closed {} launch(es) left running by a previous process", closed)
    }

    private fun recordExit(id: String, exitCode: Int) {
        tx {
            Launches.update({ Launches.id eq id }) {
                it[finishedAt] = System.currentTimeMillis()
                it[Launches.exitCode] = exitCode
            }
        }
    }

    private fun recordFailure(id: String, message: String) {
        tx {
            Launches.update({ Launches.id eq id }) {
                it[finishedAt] = System.currentTimeMillis()
                it[failure] = message.take(2048)
            }
        }
    }

    private fun ResultRow.toSummary(runs: List<ExecutionRunSummaryDto>) = LaunchSummaryDto(
        id = this[Launches.id],
        appVersionId = this[Launches.appVersionId],
        sequence = this[Launches.sequence],
        startedAt = this[Launches.startedAt],
        trigger = this[Launches.trigger],
        tagSelection = this[Launches.tagSelection],
        finishedAt = this[Launches.finishedAt],
        exitCode = this[Launches.exitCode],
        failure = this[Launches.failure],
        // `trigger` is written once the process is up, so its absence is what distinguishes a
        // launch that never started from one that started and then lost the backend watching it.
        state = when {
            this[Launches.finishedAt] == null -> LaunchState.RUNNING
            this[Launches.exitCode] != null -> LaunchState.EXITED
            this[Launches.trigger] == null -> LaunchState.FAILED_TO_START
            else -> LaunchState.UNKNOWN
        },
        // Counted, never stored. A launch being polled mid-suite is the normal case, so these
        // are a running tally and `state` is what says whether they are final.
        passed = runs.count { it.status == RunStatus.PASSED },
        failed = runs.count { it.status == RunStatus.FAILED },
    )

    private fun <T> tx(block: () -> T): T = transaction(db) { block() }
}
