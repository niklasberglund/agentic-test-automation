package com.agentictest.backend.planner

import com.agentictest.backend.repo.RepoView
import com.agentictest.model.Plan
import com.agentictest.model.ToolDto
import java.security.MessageDigest

/**
 * A plan's *dependency set*: the repository elements it actually references, plus a
 * fingerprint over them. This is what decides whether a stored plan still holds — not the
 * whole-repo fingerprint, which churns on unrelated curation and would re-plan everything.
 *
 * What is hashed is each referenced element's **meaning**: ref, description, kind. What is
 * deliberately not hashed is its **locators**. A plan targets `login.login_button`; how
 * that element is found on screen is the repository's business, handled at runtime by
 * `LocatorResolver`'s priority list and tracked by locator health. Re-capturing a screen
 * and picking up a new xpath must not re-plan every test on it — the mapping is unaffected.
 *
 * A description or kind change *does* trigger a re-plan: the element the plan named no
 * longer means what it meant when the mapping was made.
 *
 * Domain tools follow the identical rule one level up. A tool's ref, description and parameter
 * names are its meaning, and they are hashed; the code behind `invoke` is its implementation,
 * and it is not. Rewriting how `mower.dock` reaches the mower is the locator case exactly —
 * the mapping from "send it home" to that ref is untouched. Rewriting what the tool claims to
 * do is the description case, and must re-plan.
 */
object PlanDependencies {

    /** Field separator (ASCII unit separator), matching `FingerprintService`. */
    private const val SEP = '\u001F'

    /** Refs the plan depends on. Mirrors exactly what `PlannerService.resolveElements` resolves. */
    fun refs(plan: Plan, views: List<RepoView>): Set<String> {
        val refs = LinkedHashSet<String>()
        plan.steps.forEach { step ->
            step.targetElementRef?.let { refs += it }
            step.assertion?.targetElementRef?.let { refs += it }
            // WAIT_FOR_VIEW resolves every element of the view as a candidate anchor,
            // so the whole view is a dependency, not just one element.
            step.expectedViewAfter?.let { viewSlug ->
                views.firstOrNull { it.slug == viewSlug }?.elements?.forEach { refs += it.ref }
            }
        }
        return refs
    }

    /** Tool refs the plan calls. */
    fun toolRefs(plan: Plan): Set<String> =
        plan.steps.mapNotNullTo(LinkedHashSet()) { it.toolRef }

    /**
     * sha256 over the referenced elements' and tools' meaning. A ref the repository no longer
     * contains hashes as `MISSING`, so an ignored or deleted element — or a tool dropped from
     * the suite — reads as a change rather than quietly dropping out of the digest.
     *
     * The tool block is appended, and is empty for a plan that calls none, so a plan without
     * tools keeps exactly the fingerprint it had before tools existed. That is what stops this
     * change from re-planning every stored test on the next run.
     */
    fun fingerprint(plan: Plan, views: List<RepoView>, tools: List<ToolDto> = emptyList()): String {
        val byRef = views.flatMap { it.elements }.associateBy { it.ref }
        val elementPart = refs(plan, views).sorted().joinToString("\n") { ref ->
            val el = byRef[ref]
            if (el == null) "$ref${SEP}MISSING"
            else "$ref$SEP${el.description}$SEP${el.kind.name}"
        }
        val toolsByRef = tools.associateBy { it.ref }
        val toolPart = toolRefs(plan).sorted().joinToString("\n") { ref ->
            val tool = toolsByRef[ref]
            if (tool == null) "TOOL$SEP$ref${SEP}MISSING"
            // Parameter *names* are part of the mapping — the plan supplies arguments by name.
            // Their descriptions are not: reworded guidance changes what a future plan would
            // put in an argument, not whether this plan's existing arguments still fit.
            else "TOOL$SEP$ref$SEP${tool.description}$SEP" +
                tool.parameters.map { it.name }.sorted().joinToString(",")
        }
        val canonical = if (toolPart.isEmpty()) elementPart else "$elementPart\n$toolPart"
        return sha256Hex(canonical.toByteArray(Charsets.UTF_8))
    }

    /**
     * Why a re-plan is happening, for the log line that records it. Refs that vanished are
     * named exactly, because that is the common case and the one worth reading; a pure
     * description/kind edit gets the generic line, since the plan row stores only the digest,
     * not per-ref history.
     *
     * [storedFingerprint] is empty only for plans written before dependency tracking existed
     * (backfilled by `V2__deterministic_plans.sql`). Those get their own line — logging a
     * change nobody made would send someone hunting for it.
     */
    fun describeDrift(
        plan: Plan,
        views: List<RepoView>,
        storedFingerprint: String,
        tools: List<ToolDto> = emptyList(),
    ): List<String> {
        if (storedFingerprint.isEmpty()) {
            return listOf(
                "it was planned before dependency tracking existed, so its mapping has never " +
                    "been checked against the repository",
            )
        }
        val byRef = views.flatMap { it.elements }.associateBy { it.ref }
        val missing = refs(plan, views).sorted().filter { it !in byRef }
            .map { "$it is no longer in the repository (deleted, ignored or renamed)" }
        val toolRefs = tools.map { it.ref }.toSet()
        val missingTools = toolRefs(plan).sorted().filter { it !in toolRefs }
            .map { "tool '$it' is no longer registered by the test suite" }

        val gone = missing + missingTools
        return gone.ifEmpty { listOf("a referenced element's or tool's description changed") }
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}
