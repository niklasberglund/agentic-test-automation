package com.agentictest.backend.planner

import com.agentictest.backend.db.Plans
import com.agentictest.backend.db.Tools
import com.agentictest.model.Plan
import com.agentictest.model.PlanStatus
import com.agentictest.model.ToolCatalogEntryDto
import com.agentictest.model.ToolDto
import com.agentictest.model.ToolParamDto
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import java.util.UUID

/**
 * The record of what domain tools a suite has registered, per app version.
 *
 * This is a **mirror**, not a registry someone edits. Tools are declared in the test suite's own
 * code and arrive with every `/api/plans/resolve`; [record] writes down what arrived. Nothing
 * here is consulted when grounding a plan — that uses the manifest from the request, which is
 * the only version guaranteed to match the code about to run.
 *
 * What it is for: giving the web UI a catalog between runs, and keeping a tool visible after it
 * is deleted from the suite. Stored plans that call the deleted tool are still in the database,
 * and "this ref used to be a tool and isn't any more" is precisely what someone reading a broken
 * plan needs to know. Rows are therefore never deleted — [ToolCatalogEntryDto.lastSeenAt] is
 * what makes a stale one legible.
 */
class ToolCatalog(private val db: Database, private val json: Json) {

    /**
     * Upsert the manifest a resolve carried. An empty list is a no-op rather than a delete: a
     * suite run with a subset of its tests, or one whose tool classes failed to load, must not
     * silently erase the catalog.
     */
    fun record(appVersionId: String, tools: List<ToolDto>, now: Long = System.currentTimeMillis()) {
        if (tools.isEmpty()) return
        tx {
            tools.forEach { tool ->
                val params = json.encodeToString(ListSerializer(ToolParamDto.serializer()), tool.parameters)
                val existing = Tools.selectAll()
                    .where { (Tools.appVersionId eq appVersionId) and (Tools.ref eq tool.ref) }
                    .firstOrNull()
                if (existing == null) {
                    Tools.insert {
                        it[Tools.id] = "tool_" + UUID.randomUUID().toString().replace("-", "").take(24)
                        it[Tools.appVersionId] = appVersionId
                        it[Tools.ref] = tool.ref
                        it[Tools.description] = tool.description
                        it[paramsJson] = params
                        it[lastSeenAt] = now
                    }
                } else {
                    Tools.update({ Tools.id eq existing[Tools.id] }) {
                        it[Tools.description] = tool.description
                        it[paramsJson] = params
                        it[lastSeenAt] = now
                    }
                }
            }
        }
    }

    /**
     * The catalog for one app version, each tool annotated with the tests whose ACTIVE plan calls
     * it. Two queries: the tools, and the plans they might appear in.
     */
    fun list(appVersionId: String): List<ToolCatalogEntryDto> = tx {
        val rows = Tools.selectAll()
            .where { Tools.appVersionId eq appVersionId }
            .orderBy(Tools.ref to SortOrder.ASC)
            .toList()
        if (rows.isEmpty()) return@tx emptyList()

        // testKeys by tool ref, from the plans that are currently in force. Superseded
        // generations are excluded: "who uses this" means who uses it now.
        val callers = mutableMapOf<String, MutableSet<String>>()
        Plans.selectAll()
            .where { (Plans.appVersionId eq appVersionId) and (Plans.status eq PlanStatus.ACTIVE.name) }
            .forEach { row ->
                val plan = runCatching { json.decodeFromString(Plan.serializer(), row[Plans.planJson]) }.getOrNull()
                plan?.steps?.mapNotNull { it.toolRef }?.forEach { ref ->
                    callers.getOrPut(ref) { linkedSetOf() } += row[Plans.testKey]
                }
            }

        rows.map { row ->
            ToolCatalogEntryDto(
                ref = row[Tools.ref],
                description = row[Tools.description],
                parameters = runCatching {
                    json.decodeFromString(ListSerializer(ToolParamDto.serializer()), row[Tools.paramsJson])
                }.getOrDefault(emptyList()),
                appVersionId = appVersionId,
                lastSeenAt = row[Tools.lastSeenAt],
                usedByTests = callers[row[Tools.ref]]?.sorted().orEmpty(),
            )
        }
    }

    private fun <T> tx(block: () -> T): T = transaction(db) { block() }
}
