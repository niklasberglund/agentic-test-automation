package com.agentictest.backend.planner

import com.agentictest.backend.repo.RepoView
import com.agentictest.model.ToolDto

/**
 * Renders the curated ACTIVE repository into a byte-deterministic text block for the
 * planner's cached system prefix. Determinism is load-bearing: any nondeterministic
 * ordering silently zeroes the prompt cache. Sorted iteration, no timestamps, no ids.
 */
object RepoContextRenderer {

    fun render(views: List<RepoView>, tools: List<ToolDto> = emptyList()): String = buildString {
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
        // Omitted entirely for a suite with no tools, so those prompts stay byte-identical to
        // what they were before tools existed and keep hitting the prompt cache.
        if (tools.isNotEmpty()) append(renderTools(tools))
    }

    /**
     * The tool manifest, in the same shape as the element repository above it: a list of refs
     * to be used verbatim, each with the prose the planner grounds on. Arguments are spelled out
     * per tool because a CALL_TOOL step has to supply them by name, and an argument invented by
     * the model is as broken as an invented element ref.
     */
    private fun renderTools(tools: List<ToolDto>): String = buildString {
        appendLine("DOMAIN TOOLS")
        appendLine(
            "Actions outside the app's UI, provided by the test suite. Address one by its exact " +
                "`namespace.tool` ref with action CALL_TOOL, supplying `toolArgs` by parameter name. " +
                "Use a tool only when a step asks for something the UI cannot do.",
        )
        appendLine()
        tools.sortedBy { it.ref }.forEach { tool ->
            appendLine("- ${tool.ref}  ${tool.description}")
            tool.parameters.sortedBy { it.name }.forEach { param ->
                append("    * ${param.name}")
                append(if (param.required) " (required)" else " (optional)")
                if (param.description.isNotBlank()) append("  ${param.description}")
                param.example?.let { append("  e.g. \"$it\"") }
                appendLine()
            }
        }
        appendLine()
    }
}
