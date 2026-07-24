package com.agentictest.backend.planner

import com.agentictest.backend.repo.RepoView

/**
 * Renders the curated ACTIVE repository into a byte-deterministic text block for the
 * planner's cached system prefix. Determinism is load-bearing: any nondeterministic
 * ordering silently zeroes the prompt cache. Sorted iteration, no timestamps, no ids.
 */
object RepoContextRenderer {

    fun render(views: List<RepoView>): String = buildString {
        appendLine("ELEMENT REPOSITORY")
        appendLine("Each element is addressed by a `view.element` ref. Use these refs verbatim.")
        appendLine()
        views.sortedBy { it.slug }.forEach { view ->
            appendLine("## VIEW ${view.slug}")
            if (view.description.isNotBlank()) appendLine("description: ${view.description}")
            view.elements.sortedBy { it.slug }.forEach { el ->
                append("- ${el.ref}  [${el.kind}]")
                if (el.description.isNotBlank()) append("  ${el.description}")
                appendLine()
            }
            appendLine()
        }
    }
}
