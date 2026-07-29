package com.agentictest.backend.planner

import com.agentictest.model.PLAN_SCHEMA_VERSION
import java.security.MessageDigest

/**
 * cacheKey = sha256(normalize(nlName + nlSteps) | appVersionId
 *                   | planSchemaVersion | promptVersion | model)
 *
 * Deliberately **not** a function of the repository. The key answers "which test is this",
 * and nothing else. Whether the stored plan is still valid against the current repository
 * is a separate question, answered by [PlanDependencies] over the elements the plan
 * actually references.
 *
 * Folding the whole-repo fingerprint in here (as this once did) meant curating any screen
 * — ignoring a single element on settings — changed the key for every test on that version.
 * Every plan then missed the cache and silently regenerated, which is exactly the
 * nondeterminism the split removes.
 */
object PlanCacheKey {

    fun compute(
        nlName: String,
        nlSteps: List<String>,
        appVersionId: String,
        model: String,
    ): String {
        val normalizedIntent = (listOf(nlName) + nlSteps)
            .joinToString("\n") { it.trim().lowercase() }
        val material = listOf(
            normalizedIntent,
            appVersionId,
            PLAN_SCHEMA_VERSION.toString(),
            PROMPT_VERSION,
            model,
        ).joinToString("|")
        return sha256Hex(material.toByteArray(Charsets.UTF_8))
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}
