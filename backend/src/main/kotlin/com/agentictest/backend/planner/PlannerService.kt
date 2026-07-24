package com.agentictest.backend.planner

import com.agentictest.backend.db.ExecutionRuns
import com.agentictest.backend.db.Locators
import com.agentictest.backend.db.Plans
import com.agentictest.backend.db.StepResults
import com.agentictest.backend.db.TestDefinitions
import com.agentictest.backend.repo.NotFoundException
import com.agentictest.backend.repo.RepoView
import com.agentictest.backend.repo.RepositoryService
import com.agentictest.model.PLAN_SCHEMA_VERSION
import com.agentictest.model.Plan
import com.agentictest.model.PlanStatus
import com.agentictest.model.PlanStep
import com.agentictest.model.ReportRunRequest
import com.agentictest.model.ResolveRequest
import com.agentictest.model.ResolveResponse
import com.agentictest.model.ResolvedElement
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

class PlannerService(
    private val repo: RepositoryService,
    private val claudeClient: ClaudeClient,
    private val json: Json,
    private val db: Database,
) {

    /** Resolve a test to a plan: cache hit → stored plan (zero LLM); miss → generate + validate + store. */
    fun resolve(request: ResolveRequest): ResolveResponse {
        val app = repo.findAppByName(request.appName)
            ?: throw NotFoundException("app '${request.appName}' not found — populate the repository first")
        val version = repo.findVersion(app.id, request.appVersionLabel)
            ?: throw NotFoundException("app version ${request.appName}/${request.appVersionLabel} not found — populate the repository first")
        upsertTestDefinition(version.id, request.testKey, request.nlName, request.nlSteps)

        val repoViews = repo.activeRepo(version.id)
        val fingerprint = repo.repoFingerprint(version.id)
        val cacheKey = PlanCacheKey.compute(request.nlName, request.nlSteps, version.id, fingerprint, claudeClient.model)

        findActivePlan(cacheKey)?.let { (planId, plan) ->
            return ResolveResponse(planId, fromCache = true, plan = plan, resolvedElements = resolveElements(plan, repoViews))
        }

        val steps = generateValidatedSteps(request.nlName, request.nlSteps, repoViews, extraFeedback = null)
        val plan = Plan(PLAN_SCHEMA_VERSION, request.testKey, version.id, steps)
        val planId = insertPlan(cacheKey, request.testKey, version.id, plan, fingerprint, generation = 1)
        return ResolveResponse(planId, fromCache = false, plan = plan, resolvedElements = resolveElements(plan, repoViews))
    }

    /** Self-heal: re-plan with failure context, supersede the ACTIVE plan for the same cacheKey. */
    fun heal(planId: String, failureMessage: String): ResolveResponse {
        val row = tx {
            Plans.selectAll().where { Plans.id eq planId }.firstOrNull()
        } ?: throw NotFoundException("plan $planId not found")

        val cacheKey = row[Plans.cacheKey]
        val testKey = row[Plans.testKey]
        val appVersionId = row[Plans.appVersionId]
        val generation = row[Plans.generation]

        val repoViews = repo.activeRepo(appVersionId)
        val fingerprint = repo.repoFingerprint(appVersionId)
        val prior = json.decodeFromString(Plan.serializer(), row[Plans.planJson])
        val feedback = "The previous plan failed at runtime: $failureMessage\n" +
            "Previous plan steps: " + prior.steps.joinToString("; ") { "${it.id}:${it.action}:${it.targetElementRef ?: "-"}" }

        val steps = generateValidatedSteps(testKey.humanize(), prior.steps.map { it.description }, repoViews, extraFeedback = feedback)
        val plan = Plan(PLAN_SCHEMA_VERSION, testKey, appVersionId, steps)

        tx {
            Plans.update({ Plans.id eq planId }) { it[status] = PlanStatus.INVALIDATED.name }
        }
        val newId = insertPlan(cacheKey, testKey, appVersionId, plan, fingerprint, generation = generation + 1)
        return ResolveResponse(newId, fromCache = false, plan = plan, resolvedElements = resolveElements(plan, repoViews))
    }

    /** Persist a run and feed locator health (success/failure counts on the used locator). */
    fun reportRun(request: ReportRunRequest) {
        tx {
            val runId = newId("run")
            ExecutionRuns.insert {
                it[id] = runId
                it[planId] = request.planId
                it[status] = request.status.name
                it[healAttempts] = request.healAttempts
                it[createdAt] = System.currentTimeMillis()
            }
            request.stepResults.forEach { sr ->
                StepResults.insert {
                    it[id] = newId("sr")
                    it[StepResults.runId] = runId
                    it[stepId] = sr.stepId
                    it[usedLocatorId] = sr.usedLocatorId
                    it[passed] = if (sr.passed) 1 else 0
                    it[message] = sr.message
                }
                sr.usedLocatorId?.let { locId ->
                    val col = if (sr.passed) Locators.successCount else Locators.failureCount
                    val current = Locators.selectAll().where { Locators.id eq locId }.firstOrNull()?.get(col)
                    if (current != null) {
                        Locators.update({ Locators.id eq locId }) { it[col] = current + 1 }
                    }
                }
            }
        }
    }

    fun listPlans(testKey: String?): List<com.agentictest.model.StoredPlanDto> = tx {
        val query = if (testKey != null) {
            Plans.selectAll().where { Plans.testKey eq testKey }
        } else {
            Plans.selectAll()
        }
        query.orderBy(Plans.createdAt to SortOrder.DESC).map { row ->
            com.agentictest.model.StoredPlanDto(
                id = row[Plans.id],
                cacheKey = row[Plans.cacheKey],
                testKey = row[Plans.testKey],
                appVersionId = row[Plans.appVersionId],
                status = PlanStatus.valueOf(row[Plans.status]),
                generation = row[Plans.generation],
                model = row[Plans.model],
                createdAt = row[Plans.createdAt],
                plan = json.decodeFromString(Plan.serializer(), row[Plans.planJson]),
            )
        }
    }

    fun invalidatePlan(planId: String) {
        val updated = tx {
            Plans.update({ Plans.id eq planId }) { it[status] = PlanStatus.INVALIDATED.name }
        }
        if (updated == 0) throw NotFoundException("plan $planId not found")
    }

    // ---- internals ----------------------------------------------------------

    private fun generateValidatedSteps(
        nlName: String,
        nlSteps: List<String>,
        repoViews: List<RepoView>,
        extraFeedback: String?,
    ): List<PlanStep> {
        val repoContext = RepoContextRenderer.render(repoViews)

        var ctx = PlanPromptBuilder.context(nlName, nlSteps, repoContext, validationFeedback = extraFeedback)
        var steps = claudeClient.generateSteps(ctx)
        var problems = PlanValidator.validate(steps, repoViews)
        if (problems.isEmpty()) return steps

        // One retry with validation errors appended to the prompt.
        val feedback = (listOfNotNull(extraFeedback) + problems).joinToString("\n")
        ctx = PlanPromptBuilder.context(nlName, nlSteps, repoContext, validationFeedback = feedback)
        steps = claudeClient.generateSteps(ctx)
        problems = PlanValidator.validate(steps, repoViews)
        if (problems.isNotEmpty()) {
            throw UngroundableStepException("cannot ground step(s): " + problems.joinToString("; "))
        }
        return steps
    }

    private fun resolveElements(plan: Plan, repoViews: List<RepoView>): List<ResolvedElement> {
        val byRef = repoViews.flatMap { it.elements }.associateBy { it.ref }
        val refs = LinkedHashSet<String>()
        plan.steps.forEach { step ->
            step.targetElementRef?.let { refs += it }
            step.assertion?.targetElementRef?.let { refs += it }
            step.expectedViewAfter?.let { viewSlug ->
                repoViews.firstOrNull { it.slug == viewSlug }?.elements?.forEach { refs += it.ref }
            }
        }
        return refs.mapNotNull { ref ->
            byRef[ref]?.let { ResolvedElement(ref = ref, kind = it.kind, locators = it.locators) }
        }
    }

    private fun findActivePlan(cacheKey: String): Pair<String, Plan>? = tx {
        Plans.selectAll()
            .where { (Plans.cacheKey eq cacheKey) and (Plans.status eq PlanStatus.ACTIVE.name) }
            .orderBy(Plans.generation to SortOrder.DESC)
            .firstOrNull()
            ?.let { it[Plans.id] to json.decodeFromString(Plan.serializer(), it[Plans.planJson]) }
    }

    private fun insertPlan(
        cacheKey: String,
        testKey: String,
        appVersionId: String,
        plan: Plan,
        fingerprint: String,
        generation: Int,
    ): String = tx {
        val id = newId("plan")
        Plans.insert {
            it[Plans.id] = id
            it[Plans.cacheKey] = cacheKey
            it[Plans.testKey] = testKey
            it[Plans.appVersionId] = appVersionId
            it[planJson] = json.encodeToString(Plan.serializer(), plan)
            it[status] = PlanStatus.ACTIVE.name
            it[repoFingerprint] = fingerprint
            it[model] = claudeClient.model
            it[promptVersion] = PROMPT_VERSION
            it[Plans.generation] = generation
            it[createdAt] = System.currentTimeMillis()
        }
        id
    }

    private fun upsertTestDefinition(appVersionId: String, testKey: String, nlName: String, nlSteps: List<String>) = tx {
        val existing = TestDefinitions.selectAll()
            .where { (TestDefinitions.appVersionId eq appVersionId) and (TestDefinitions.testKey eq testKey) }
            .firstOrNull()
        val stepsJson = json.encodeToString(nlSteps)
        if (existing == null) {
            TestDefinitions.insert {
                it[id] = newId("td")
                it[TestDefinitions.appVersionId] = appVersionId
                it[TestDefinitions.testKey] = testKey
                it[TestDefinitions.nlName] = nlName
                it[TestDefinitions.nlSteps] = stepsJson
                it[updatedAt] = System.currentTimeMillis()
            }
        } else {
            TestDefinitions.update({ TestDefinitions.id eq existing[TestDefinitions.id] }) {
                it[TestDefinitions.nlName] = nlName
                it[TestDefinitions.nlSteps] = stepsJson
                it[updatedAt] = System.currentTimeMillis()
            }
        }
    }

    private fun <T> tx(block: () -> T): T = transaction(db) { block() }

    private fun String.humanize(): String = replace('-', ' ').replace('_', ' ')

    companion object {
        private fun newId(prefix: String): String = "${prefix}_" + UUID.randomUUID().toString().replace("-", "").take(24)
    }
}
