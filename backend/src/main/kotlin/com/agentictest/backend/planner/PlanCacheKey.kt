package com.agentictest.backend.planner

import com.agentictest.model.PLAN_SCHEMA_VERSION
import java.security.MessageDigest

/**
 * cacheKey = sha256(normalize(nlName + nlSteps) | appVersionId | repoFingerprint
 *                   | planSchemaVersion | promptVersion | model)
 * A change to any input yields a new key; the plan cache is keyed on this.
 */
object PlanCacheKey {

    fun compute(
        nlName: String,
        nlSteps: List<String>,
        appVersionId: String,
        repoFingerprint: String,
        model: String,
    ): String {
        val normalizedIntent = (listOf(nlName) + nlSteps)
            .joinToString("\n") { it.trim().lowercase() }
        val material = listOf(
            normalizedIntent,
            appVersionId,
            repoFingerprint,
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
