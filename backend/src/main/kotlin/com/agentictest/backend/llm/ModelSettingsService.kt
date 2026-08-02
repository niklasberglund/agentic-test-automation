package com.agentictest.backend.llm

import com.agentictest.backend.db.Settings
import com.agentictest.model.ModelSettingsDto
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.upsert

/**
 * Which model each of the two LLM-backed features uses. Global, not per app version: these are
 * infrastructure choices about how the backend reaches a provider, not facts about an app.
 *
 * **The value is read per call, never captured at construction.** Both clients are built once at
 * startup, so a model captured into a constructor would need a backend restart to change — and
 * the whole point of putting this in the UI is that switching the naming model and re-capturing
 * is a ten-second experiment. [plannerModel] and [namingModel] are therefore properties the
 * clients read on every request.
 *
 * Cached in memory because of that: a per-request SELECT for a value that changes a few times a
 * year is a query in the hot path of the planner's cache-key computation.
 */
class ModelSettingsService(private val db: Database) {

    @Volatile
    private var cached: ModelSettingsDto = load()

    val plannerModel: String get() = cached.plannerModel
    val namingModel: String get() = cached.namingModel

    fun current(): ModelSettingsDto = cached

    fun update(settings: ModelSettingsDto): ModelSettingsDto {
        transaction(db) {
            put(PLANNER_KEY, settings.plannerModel)
            put(NAMING_KEY, settings.namingModel)
        }
        cached = settings
        logger.info(
            "model settings updated: planner={} naming={}",
            settings.plannerModel,
            settings.namingModel,
        )
        return settings
    }

    private fun put(key: String, value: String) {
        Settings.upsert(Settings.key) {
            it[Settings.key] = key
            it[Settings.value] = value
        }
    }

    /**
     * Stored row wins, then the env var, then the catalog default — which is the model that was
     * compiled in before any of this was selectable, so a backend upgraded with an empty settings
     * table behaves exactly as it did. The env vars are how a deployment sets a house default
     * without anyone having to open the UI first.
     */
    private fun load(): ModelSettingsDto {
        val stored = transaction(db) {
            Settings.selectAll().associate { it[Settings.key] to it[Settings.value] }
        }
        return ModelSettingsDto(
            plannerModel = stored[PLANNER_KEY]
                ?: System.getenv("OPENROUTER_PLANNER_MODEL")?.takeIf { it.isNotBlank() }
                ?: ModelCatalog.DEFAULT_PLANNER_MODEL,
            namingModel = stored[NAMING_KEY]
                ?: System.getenv("OPENROUTER_NAMING_MODEL")?.takeIf { it.isNotBlank() }
                ?: ModelCatalog.DEFAULT_NAMING_MODEL,
        )
    }

    companion object {
        private const val PLANNER_KEY = "planner_model"
        private const val NAMING_KEY = "naming_model"
        private val logger = org.slf4j.LoggerFactory.getLogger(ModelSettingsService::class.java)
    }
}
