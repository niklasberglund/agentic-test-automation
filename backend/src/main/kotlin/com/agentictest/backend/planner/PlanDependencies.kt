package com.agentictest.backend.planner

import com.agentictest.backend.repo.RepoView
import com.agentictest.model.Plan
import java.security.MessageDigest

/**
 * A plan's *dependency set*: the repository elements it actually references, plus a
 * fingerprint over them. This is what decides whether a stored plan is still valid —
 * not the whole-repo fingerprint, which churns on unrelated curation.
 *
 * What is hashed is each referenced element's **meaning**: ref, description, kind. What is
 * deliberately not hashed is its **locators**. A plan targets `login.login_button`; how
 * that element is found on screen is the repository's business, handled at runtime by
 * `LocatorResolver`'s priority list and tracked by locator health. Re-capturing a screen
 * and picking up a new xpath must not mark every plan on it stale — the mapping a human
 * accepted is still the right mapping.
 *
 * A description or kind change *is* stale-worthy: the element the plan named no longer
 * means what it meant when the mapping was made, so the mapping deserves another look.
 */
/**
 * A stored plan's referenced elements no longer match the repository. Terminal by design:
 * the run stops rather than re-planning, because deciding whether the change invalidates
 * the mapping is a human judgement, not one the planner should make mid-test.
 */
class PlanStaleException(
    val planId: String,
    val testKey: String,
    val drift: List<String>,
) : RuntimeException(
    "plan $planId for '$testKey' is stale — " + drift.joinToString("; ") +
        ". Review the mapping, then either fix the repository/Markdown or " +
        "DELETE /api/plans/$planId to accept a fresh plan on the next run.",
)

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

    /**
     * sha256 over the referenced elements' meaning. A ref the repository no longer contains
     * hashes as `MISSING`, so an ignored or deleted element reads as a change rather than
     * quietly dropping out of the digest.
     */
    fun fingerprint(plan: Plan, views: List<RepoView>): String {
        val byRef = views.flatMap { it.elements }.associateBy { it.ref }
        val canonical = refs(plan, views).sorted().joinToString("\n") { ref ->
            val el = byRef[ref]
            if (el == null) "$ref${SEP}MISSING"
            else "$ref$SEP${el.description}$SEP${el.kind.name}"
        }
        return sha256Hex(canonical.toByteArray(Charsets.UTF_8))
    }

    /**
     * What to tell the tester when a plan goes stale. Refs that vanished are named exactly,
     * because that is the common case and the actionable one; a pure description/kind edit
     * gets the generic line, since the plan row stores only the digest, not per-ref history.
     */
    fun describeDrift(plan: Plan, views: List<RepoView>): List<String> {
        val byRef = views.flatMap { it.elements }.associateBy { it.ref }
        val missing = refs(plan, views).sorted().filter { it !in byRef }
        return if (missing.isEmpty()) {
            listOf("a referenced element's description or kind changed")
        } else {
            missing.map { "$it is no longer in the repository (deleted, ignored or renamed)" }
        }
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}
