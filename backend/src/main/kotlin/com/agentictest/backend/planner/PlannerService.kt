package com.agentictest.backend.planner

import com.agentictest.backend.db.ExecutionRuns
import com.agentictest.backend.db.Locators
import com.agentictest.backend.db.Plans
import com.agentictest.backend.db.StepResults
import com.agentictest.backend.db.TestDefinitions
import com.agentictest.backend.repo.NotFoundException
import com.agentictest.backend.repo.RepoView
import com.agentictest.backend.repo.RepositoryService
import com.agentictest.model.ExecutionRunDetailDto
import com.agentictest.model.ExecutionRunSummaryDto
import com.agentictest.model.PLAN_SCHEMA_VERSION
import com.agentictest.model.Plan
import com.agentictest.model.PlanStatus
import com.agentictest.model.PlanStep
import com.agentictest.model.ReportRunRequest
import com.agentictest.model.ResolveRequest
import com.agentictest.model.ResolveResponse
import com.agentictest.model.ResolvedElement
import com.agentictest.model.RunStatus
import com.agentictest.model.RunStepDto
import com.agentictest.model.ToolDto
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.Op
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
    private val plannerClient: PlannerModelClient,
    private val json: Json,
    /** Exposed so services that read runs alongside their own tables share one connection. */
    val db: Database,
    val tools: ToolCatalog = ToolCatalog(db, json),
) {

    /**
     * Resolve a test to a plan. Three outcomes:
     *
     * - **Cache hit, dependencies intact** → the stored plan, verbatim, zero LLM. The
     *   overwhelmingly common case, and what makes a plan reproducible: the same Markdown
     *   against an unchanged repository executes the same steps forever.
     * - **Cache miss** → generate, validate, store, run.
     * - **Cache hit, dependencies moved** → re-plan, superseding the stored plan at
     *   `generation + 1`. An element the plan names changed meaning or left the repository,
     *   so the mapping was made against something that no longer exists.
     *
     * Note what the third case is *not*: it is not "any repository change re-plans". Only the
     * elements this plan actually references count, so curating an unrelated screen leaves the
     * plan alone (see [PlanCacheKey] and [PlanDependencies]). That is the whole determinism
     * property, and it holds without a human in the loop.
     *
     * A re-plan is logged with the drift that caused it, because it is the one moment a test's
     * steps change without anyone editing the Markdown.
     *
     * Domain tools travel on the request ([ResolveRequest.tools]) and are treated as a second
     * grounding source alongside the element repository: rendered into the prompt, checked by
     * [PlanValidator], and folded into the dependency fingerprint. They are recorded in the
     * [ToolCatalog] purely so the web UI has something to show between runs.
     */
    fun resolve(request: ResolveRequest): ResolveResponse {
        val app = repo.findAppByName(request.appName)
            ?: throw NotFoundException("app '${request.appName}' not found — populate the repository first")
        val version = repo.findVersion(app.id, request.appVersionLabel)
            ?: throw NotFoundException("app version ${request.appName}/${request.appVersionLabel} not found — populate the repository first")
        upsertTestDefinition(version.id, request.testKey, request.nlName, request.nlSteps)
        tools.record(version.id, request.tools)

        val repoViews = repo.activeRepo(version.id)
        val toolManifest = request.tools
        val cacheKey = PlanCacheKey.compute(
            request.nlName, request.nlSteps, version.id, plannerClient.model,
            promptVersion = PlanPromptBuilder.promptVersion(toolManifest.isNotEmpty()),
        )

        val stored = findActivePlan(cacheKey)
        if (stored != null) {
            val current = PlanDependencies.fingerprint(stored.plan, repoViews, toolManifest)
            if (current == stored.dependencyFingerprint) {
                return ResolveResponse(stored.id, fromCache = true, plan = stored.plan, resolvedElements = resolveElements(stored.plan, repoViews))
            }
            logger.info(
                "Re-planning '{}' (plan {} → generation {}): {}",
                request.testKey, stored.id, stored.generation + 1,
                PlanDependencies.describeDrift(stored.plan, repoViews, stored.dependencyFingerprint, toolManifest)
                    .joinToString("; "),
            )
            tx { Plans.update({ Plans.id eq stored.id }) { it[status] = PlanStatus.INVALIDATED.name } }
        }

        val generation = nextGeneration(cacheKey)
        val steps = try {
            generateValidatedSteps(request.nlName, request.nlSteps, repoViews, toolManifest, extraFeedback = null)
        } catch (e: UngroundableStepException) {
            // Record the attempt before rethrowing. Without this the failure exists only as a
            // 422 the suite turns into a stack trace: no plan means no run to report, so the
            // one thing the report never showed was a test that could not be planned at all.
            recordFailedPlan(cacheKey, request.testKey, version.id, e, repoViews, toolManifest, generation)
            throw e
        }
        val plan = Plan(PLAN_SCHEMA_VERSION, request.testKey, version.id, steps)
        val planId = insertPlan(
            cacheKey, request.testKey, version.id, plan, repoViews, toolManifest,
            generation = generation,
        )
        return ResolveResponse(planId, fromCache = false, plan = plan, resolvedElements = resolveElements(plan, repoViews))
    }

    /** Persist a run and feed locator health (success/failure counts on the used locator). */
    fun reportRun(request: ReportRunRequest) {
        tx {
            val runId = newId("run")
            ExecutionRuns.insert {
                it[id] = runId
                it[planId] = request.planId
                it[status] = request.status.name
                it[createdAt] = System.currentTimeMillis()
                // Null when the suite was started by hand. That is the ad-hoc path, and it is
                // permanent — see `V7__launches.sql`.
                it[launchId] = request.launchId
            }
            request.stepResults.forEach { sr ->
                StepResults.insert {
                    it[id] = newId("sr")
                    it[StepResults.runId] = runId
                    it[stepId] = sr.stepId
                    it[usedLocatorId] = sr.usedLocatorId
                    it[passed] = if (sr.passed) 1 else 0
                    it[message] = sr.message
                    it[failureScreenshotBlob] = sr.failureScreenshotBlob
                    it[failurePageSourceBlob] = sr.failurePageSourceBlob
                    it[toolOutput] = sr.toolOutput?.take(4096)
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

    /**
     * Newest first. Three queries regardless of how many runs there are — the runs, their plans,
     * and the failed step of each — rather than one per row.
     *
     * [launchId] narrows to one invocation of the suite; the launch detail route reads it that
     * way rather than filtering a full listing client-side, so the query count stays the same
     * whether there is one launch or a thousand.
     */
    fun listRuns(launchId: String? = null): List<ExecutionRunSummaryDto> = tx {
        val runs = (
            if (launchId == null) ExecutionRuns.selectAll()
            else ExecutionRuns.selectAll().where { ExecutionRuns.launchId eq launchId }
            ).orderBy(ExecutionRuns.createdAt to SortOrder.DESC).toList()
        if (runs.isEmpty()) return@tx emptyList()

        val runIds = runs.map { it[ExecutionRuns.id] }
        val plans = Plans.selectAll()
            .where { Plans.id inList runs.map { r -> r[ExecutionRuns.planId] }.distinct() }
            .associate { it[Plans.id] to (it[Plans.testKey] to json.decodeFromString(Plan.serializer(), it[Plans.planJson])) }
        // Execution stops at the first failure, so there is at most one failed row per run.
        val failedStepIds = StepResults.selectAll()
            .where { (StepResults.runId inList runIds) and (StepResults.passed eq 0) }
            .associate { it[StepResults.runId] to it[StepResults.stepId] }

        runs.map { row ->
            val plan = plans[row[ExecutionRuns.planId]]
            ExecutionRunSummaryDto(
                id = row[ExecutionRuns.id],
                planId = row[ExecutionRuns.planId],
                // Plans are only ever soft-invalidated, so a missing one means the row was
                // removed out of band. Surface the run rather than dropping it.
                testKey = plan?.first ?: "(unknown plan)",
                status = RunStatus.valueOf(row[ExecutionRuns.status]),
                createdAt = row[ExecutionRuns.createdAt],
                stepCount = plan?.second?.steps?.size ?: 0,
                failedStepId = failedStepIds[row[ExecutionRuns.id]],
                launchId = row[ExecutionRuns.launchId],
            )
        }
    }

    /** One run with its attempted steps, each plan step joined to how it went. */
    fun getRun(runId: String): ExecutionRunDetailDto = tx {
        val run = ExecutionRuns.selectAll().where { ExecutionRuns.id eq runId }.firstOrNull()
            ?: throw NotFoundException("run $runId not found")
        val planRow = Plans.selectAll().where { Plans.id eq run[ExecutionRuns.planId] }.firstOrNull()
            ?: throw NotFoundException("plan ${run[ExecutionRuns.planId]} for run $runId not found")

        val plan = json.decodeFromString(Plan.serializer(), planRow[Plans.planJson])
        val results = StepResults.selectAll()
            .where { StepResults.runId eq runId }
            .associateBy { it[StepResults.stepId] }

        // Plan order, attempted steps only — a step with no result never ran.
        val steps = plan.steps.mapNotNull { step ->
            results[step.id]?.let { result ->
                RunStepDto(
                    stepId = step.id,
                    description = step.description,
                    action = step.action,
                    // An ASSERT carries its ref on the assertion, not on the step. Mirror
                    // `Executor`'s fallback so the storyboard can resolve a screenshot for
                    // an assert frame instead of drawing it blank.
                    targetElementRef = step.targetElementRef ?: step.assertion?.targetElementRef,
                    inputData = step.inputData,
                    passed = result[StepResults.passed] == 1,
                    message = result[StepResults.message],
                    usedLocatorId = result[StepResults.usedLocatorId],
                    failureScreenshotBlob = result[StepResults.failureScreenshotBlob],
                    failurePageSourceBlob = result[StepResults.failurePageSourceBlob],
                    toolRef = step.toolRef,
                    toolArgs = step.toolArgs,
                    toolOutput = result[StepResults.toolOutput],
                )
            }
        }

        ExecutionRunDetailDto(
            id = run[ExecutionRuns.id],
            planId = run[ExecutionRuns.planId],
            testKey = planRow[Plans.testKey],
            status = RunStatus.valueOf(run[ExecutionRuns.status]),
            createdAt = run[ExecutionRuns.createdAt],
            stepCount = plan.steps.size,
            failedStepId = steps.firstOrNull { !it.passed }?.stepId,
            appVersionId = planRow[Plans.appVersionId],
            model = planRow[Plans.model],
            generation = planRow[Plans.generation],
            steps = steps,
        )
    }

    /**
     * [status] narrows to one kind of row, which is how the report reads planning failures
     * (`?status=FAILED`) without pulling every plan the repository has ever stored.
     */
    fun listPlans(testKey: String? = null, status: PlanStatus? = null): List<com.agentictest.model.StoredPlanDto> = tx {
        val query = Plans.selectAll().where {
            var op: Op<Boolean> = Op.TRUE
            if (testKey != null) op = op and (Plans.testKey eq testKey)
            if (status != null) op = op and (Plans.status eq status.name)
            op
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
                error = row[Plans.error],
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
        tools: List<ToolDto>,
        extraFeedback: String?,
    ): List<PlanStep> {
        val repoContext = RepoContextRenderer.render(repoViews, tools)
        val hasTools = tools.isNotEmpty()

        var ctx = PlanPromptBuilder.context(nlName, nlSteps, repoContext, extraFeedback, hasTools)
        var steps = plannerClient.generateSteps(ctx)
        var problems = PlanValidator.validate(steps, repoViews, tools)
        if (problems.isEmpty()) return steps

        // One retry with validation errors appended to the prompt.
        val feedback = (listOfNotNull(extraFeedback) + problems).joinToString("\n")
        ctx = PlanPromptBuilder.context(nlName, nlSteps, repoContext, feedback, hasTools)
        steps = plannerClient.generateSteps(ctx)
        problems = PlanValidator.validate(steps, repoViews, tools)
        if (problems.isNotEmpty()) {
            throw UngroundableStepException(
                "cannot ground step(s): " + problems.joinToString("; "),
                attempted = steps,
            )
        }
        return steps
    }

    /**
     * Store a grounding failure as a [PlanStatus.FAILED] plan row, so the web report can show
     * that this test could not be planned at all.
     *
     * It is a plans row rather than a table of its own because it is the same thing at the same
     * key: the attempt that would have become generation N. Nothing reads it as a plan —
     * [findActivePlan] filters on ACTIVE — so a failure can never be executed, and the next
     * resolve regenerates from scratch exactly as it did before this existed.
     *
     * Recording it must never replace the failure being reported, so a write that itself fails
     * is logged and swallowed: the caller is mid-throw with the real diagnosis.
     */
    private fun recordFailedPlan(
        cacheKey: String,
        testKey: String,
        appVersionId: String,
        failure: UngroundableStepException,
        repoViews: List<RepoView>,
        tools: List<ToolDto>,
        generation: Int,
    ) {
        val plan = Plan(PLAN_SCHEMA_VERSION, testKey, appVersionId, failure.attempted)
        try {
            tx {
                Plans.insert {
                    it[Plans.id] = newId("plan")
                    it[Plans.cacheKey] = cacheKey
                    it[Plans.testKey] = testKey
                    it[Plans.appVersionId] = appVersionId
                    it[planJson] = json.encodeToString(Plan.serializer(), plan)
                    it[status] = PlanStatus.FAILED.name
                    it[repoFingerprint] = repo.repoFingerprint(appVersionId)
                    it[dependencyFingerprint] = PlanDependencies.fingerprint(plan, repoViews, tools)
                    it[model] = plannerClient.model
                    it[promptVersion] = PlanPromptBuilder.promptVersion(tools.isNotEmpty())
                    it[Plans.generation] = generation
                    it[createdAt] = System.currentTimeMillis()
                    it[error] = failure.message
                }
            }
            logger.warn("Test '{}' could not be planned: {}", testKey, failure.message)
        } catch (e: Exception) {
            logger.warn("Could not record the planning failure for '{}'", testKey, e)
        }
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

    private data class StoredPlan(val id: String, val plan: Plan, val dependencyFingerprint: String, val generation: Int)

    /**
     * Generation counts how many times a human has accepted a re-plan for this test —
     * superseded rows stay for history, so it only advances when someone invalidated the
     * previous plan and let the next run regenerate.
     */
    private fun nextGeneration(cacheKey: String): Int = tx {
        (
            Plans.selectAll().where { Plans.cacheKey eq cacheKey }
                .maxOfOrNull { it[Plans.generation] } ?: 0
            ) + 1
    }

    private fun findActivePlan(cacheKey: String): StoredPlan? = tx {
        Plans.selectAll()
            .where { (Plans.cacheKey eq cacheKey) and (Plans.status eq PlanStatus.ACTIVE.name) }
            .orderBy(Plans.generation to SortOrder.DESC)
            .firstOrNull()
            ?.let {
                StoredPlan(
                    id = it[Plans.id],
                    plan = json.decodeFromString(Plan.serializer(), it[Plans.planJson]),
                    dependencyFingerprint = it[Plans.dependencyFingerprint],
                    generation = it[Plans.generation],
                )
            }
    }

    private fun insertPlan(
        cacheKey: String,
        testKey: String,
        appVersionId: String,
        plan: Plan,
        repoViews: List<RepoView>,
        tools: List<ToolDto>,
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
            // Kept for provenance — "what did the whole repo look like when this was planned".
            // It is not what validity is judged on; dependencyFingerprint is.
            it[repoFingerprint] = repo.repoFingerprint(appVersionId)
            it[dependencyFingerprint] = PlanDependencies.fingerprint(plan, repoViews, tools)
            it[model] = plannerClient.model
            it[promptVersion] = PlanPromptBuilder.promptVersion(tools.isNotEmpty())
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

    companion object {
        private val logger = org.slf4j.LoggerFactory.getLogger(PlannerService::class.java)

        private fun newId(prefix: String): String = "${prefix}_" + UUID.randomUUID().toString().replace("-", "").take(24)
    }
}
