package com.agentictest.backend.db

import org.jetbrains.exposed.sql.Table

object Apps : Table("apps") {
    val id = varchar("id", 64)
    val name = varchar("name", 256)
    val platform = varchar("platform", 32)
    val createdAt = long("created_at")
    override val primaryKey = PrimaryKey(id)
}

object AppVersions : Table("app_versions") {
    val id = varchar("id", 64)
    val appId = varchar("app_id", 64)
    val label = varchar("label", 128)
    val createdAt = long("created_at")
    override val primaryKey = PrimaryKey(id)
}

object Views : Table("views") {
    val id = varchar("id", 64)
    val appVersionId = varchar("app_version_id", 64)
    val slug = varchar("slug", 128)
    val description = varchar("description", 2048)
    val fingerprint = varchar("fingerprint", 128)
    val viewSource = varchar("source", 16)
    val status = varchar("status", 16)
    val screenshotBlob = varchar("screenshot_blob", 128).nullable()
    val pageSourceBlob = varchar("page_source_blob", 128).nullable()
    val createdAt = long("created_at")
    override val primaryKey = PrimaryKey(id)
}

object Elements : Table("elements") {
    val id = varchar("id", 64)
    val viewId = varchar("view_id", 64)
    val slug = varchar("slug", 128)
    val description = varchar("description", 2048)
    val kind = varchar("kind", 32)
    val bboxX = integer("bbox_x").nullable()
    val bboxY = integer("bbox_y").nullable()
    val bboxW = integer("bbox_w").nullable()
    val bboxH = integer("bbox_h").nullable()
    val status = varchar("status", 16)
    val createdAt = long("created_at")

    /**
     * Stable across captures of the same screen, so a re-capture can add what it revealed
     * without duplicating what is already here. Null on rows written before V4 — those
     * views stay on the blobs-only dedup path, see the migration.
     */
    val identityKey = varchar("identity_key", 2100).nullable()
    override val primaryKey = PrimaryKey(id)
}

object Locators : Table("locators") {
    val id = varchar("id", 64)
    val elementId = varchar("element_id", 64)
    val strategy = varchar("strategy", 32)
    val value = varchar("value", 2048)
    val priority = integer("priority")
    val successCount = integer("success_count")
    val failureCount = integer("failure_count")
    override val primaryKey = PrimaryKey(id)
}

object Transitions : Table("transitions") {
    val id = varchar("id", 64)
    val fromViewId = varchar("from_view_id", 64)
    val toViewId = varchar("to_view_id", 64)
    val triggerElementId = varchar("trigger_element_id", 64).nullable()
    val createdAt = long("created_at")
    override val primaryKey = PrimaryKey(id)
}

object TestDefinitions : Table("test_definitions") {
    val id = varchar("id", 64)
    val appVersionId = varchar("app_version_id", 64)
    val testKey = varchar("test_key", 256)
    val nlName = varchar("nl_name", 1024)
    val nlSteps = text("nl_steps")
    val updatedAt = long("updated_at")
    override val primaryKey = PrimaryKey(id)
}

object Plans : Table("plans") {
    val id = varchar("id", 64)
    val cacheKey = varchar("cache_key", 128)
    val testKey = varchar("test_key", 256)
    val appVersionId = varchar("app_version_id", 64)
    val planJson = text("plan_json")
    val status = varchar("status", 16)
    /** Whole-repo digest at planning time. Provenance only — see [dependencyFingerprint]. */
    val repoFingerprint = varchar("repo_fingerprint", 128)
    /** Digest over just the elements this plan references. What staleness is judged on. */
    val dependencyFingerprint = varchar("dependency_fingerprint", 128)
    val model = varchar("model", 64)
    val promptVersion = varchar("prompt_version", 32)
    val generation = integer("generation")
    val createdAt = long("created_at")
    override val primaryKey = PrimaryKey(id)
}

object ExecutionRuns : Table("execution_runs") {
    val id = varchar("id", 64)
    val planId = varchar("plan_id", 64)
    val status = varchar("status", 16)
    val createdAt = long("created_at")
    override val primaryKey = PrimaryKey(id)
}

object StepResults : Table("step_results") {
    val id = varchar("id", 64)
    val runId = varchar("run_id", 64)
    val stepId = varchar("step_id", 64)
    val usedLocatorId = varchar("used_locator_id", 64).nullable()
    val passed = integer("passed")
    val message = varchar("message", 2048).nullable()
    /** Blob hashes captured at the moment of failure — set only on the step that failed. */
    val failureScreenshotBlob = varchar("failure_screenshot_blob", 128).nullable()
    val failurePageSourceBlob = varchar("failure_page_source_blob", 128).nullable()
    /** What a CALL_TOOL step's tool reported. Null for every UI action. */
    val toolOutput = varchar("tool_output", 4096).nullable()
    override val primaryKey = PrimaryKey(id)
}

/**
 * Last-seen manifest of the domain tools a suite registered, per app version.
 *
 * A cache for the UI and for provenance, not the authority: the authority is whatever the
 * runner sends with a resolve, because that is what will actually execute. See
 * `V5__custom_tools.sql`.
 */
object Tools : Table("tools") {
    val id = varchar("id", 64)
    val appVersionId = varchar("app_version_id", 64)
    val ref = varchar("ref", 256)
    val description = varchar("description", 2048)
    /** Serialized `List<ToolParamDto>` — opaque here, decoded by `ToolCatalog`. */
    val paramsJson = text("params_json")
    val lastSeenAt = long("last_seen_at")
    override val primaryKey = PrimaryKey(id)
}
