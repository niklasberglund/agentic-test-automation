package com.agentictest.test.tools

import com.agentictest.model.ToolDto
import java.util.ServiceLoader

/**
 * The [AgenticTool]s available to this run, discovered from the classpath.
 *
 * Discovery is `ServiceLoader`, not a scan of a directory of scripts. A tool needs its domain's
 * SDK on the classpath, so registering one is already a build-file problem; making it a service
 * keeps compilation, types and dependency resolution, and costs the author one line in
 * `META-INF/services/com.agentictest.test.tools.AgenticTool`.
 *
 * The registry is the single source of the manifest sent to the planner *and* of the instances
 * the executor calls, so what a plan was grounded against is necessarily what will run.
 */
class ToolRegistry(tools: List<AgenticTool>) {

    private val byRef: Map<String, AgenticTool>

    init {
        val problems = tools.mapNotNull { validate(it) } +
            tools.groupBy { it.ref }.filterValues { it.size > 1 }.keys.map { ref ->
                "two tools both claim the ref '$ref'"
            }
        // Fail at startup rather than let a broken manifest reach the planner. A duplicate or
        // malformed ref would otherwise surface as a plan that grounds onto a name whose meaning
        // depends on classpath order — nondeterminism smuggled in through the back door.
        require(problems.isEmpty()) {
            "invalid domain tools: " + problems.sorted().joinToString("; ")
        }
        byRef = tools.associateBy { it.ref }
    }

    val refs: Set<String> get() = byRef.keys

    fun isEmpty(): Boolean = byRef.isEmpty()

    fun find(ref: String): AgenticTool? = byRef[ref]

    /**
     * What the backend is told. Sorted by ref, because it is rendered into the planner's cached
     * prompt prefix and classpath order is not stable enough to hash a prompt on.
     */
    fun manifest(): List<ToolDto> = byRef.values.sortedBy { it.ref }.map { tool ->
        ToolDto(
            ref = tool.ref,
            description = tool.description,
            parameters = tool.parameters.map { it.toDto() },
        )
    }

    private fun validate(tool: AgenticTool): String? = when {
        !REF.matches(tool.ref) ->
            "'${tool.ref}' (${tool.javaClass.name}) is not a valid ref — expected lowercase " +
                "`namespace.tool`, e.g. `mower.dock`"
        tool.description.isBlank() ->
            "'${tool.ref}' has no description — the planner has nothing to ground on"
        tool.parameters.map { it.name }.toSet().size != tool.parameters.size ->
            "'${tool.ref}' declares the same parameter name twice"
        else -> null
    }

    companion object {
        /** `namespace.tool`: the same shape as a `view.element` ref, and checked for the same reason. */
        private val REF = Regex("^[a-z0-9_]+\\.[a-z0-9_]+$")

        val EMPTY = ToolRegistry(emptyList())

        fun discover(loader: ClassLoader = Thread.currentThread().contextClassLoader): ToolRegistry =
            ToolRegistry(ServiceLoader.load(AgenticTool::class.java, loader).toList())
    }
}
