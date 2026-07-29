package com.agentictest.test.tools

import com.agentictest.model.ToolParamDto

/**
 * A domain action the app under test cannot perform on itself: commanding the hardware the app
 * controls, seeding the backend it talks to, moving a simulated clock. Test authors implement
 * this in their own suite and register it via `META-INF/services`; the planner then grounds
 * plain-English steps onto it exactly as it grounds "tap the login button" onto an element ref.
 *
 * ### Where this runs
 *
 * In the **test process**, next to the device — never in the backend. A tool needs the domain's
 * SDK, its credentials and its network, and the machine running the tests is the one that has
 * them. The backend only ever sees [describe]'s output, which it uses for grounding and shows in
 * the web UI's tool catalog.
 *
 * ### The contract
 *
 * - [ref] is `namespace.tool`, unique across the suite, and is the name a plan stores. Renaming
 *   it re-plans every test that calls it, so treat it as API.
 * - [description] and the parameter descriptions are **grounding data**, not documentation. They
 *   are the entire basis on which the planner decides whether a step means this tool. Changing
 *   the wording re-plans the tests that call it, on purpose: the tool no longer claims what it
 *   claimed when the mapping was made.
 * - [invoke] **throws to fail the step**. Returning normally means it worked; the returned
 *   summary is recorded on the run and is the only trace the step leaves, since a tool call has
 *   no screenshot.
 *
 * Implementations must have a no-argument constructor — `ServiceLoader` instantiates them.
 *
 * ```kotlin
 * class DockMower : AgenticTool {
 *     override val ref = "mower.dock"
 *     override val description = "send the mower back to its charging station and wait until docked"
 *     override fun invoke(args: Map<String, String>): ToolResult {
 *         mowerApi.dock().awaitDocked()
 *         return ToolResult("mower docked")
 *     }
 * }
 * ```
 */
interface AgenticTool {

    /** `namespace.tool`, e.g. `mower.dock`. Lowercase, dot-separated; must be unique in the suite. */
    val ref: String

    /** What this does, phrased the way a test step would ask for it. The planner grounds on this. */
    val description: String

    /** Arguments this tool accepts. Empty for a tool that takes none. */
    val parameters: List<ToolParam> get() = emptyList()

    /**
     * Do the thing. [args] holds exactly the parameters the plan supplied, keyed by
     * [ToolParam.name] — validated at planning time, so every required one is present.
     *
     * Throw to fail the step. Any exception becomes an ordinary step failure carrying its
     * message; there is no retry and no re-plan.
     */
    fun invoke(args: Map<String, String>): ToolResult
}

/**
 * One argument of an [AgenticTool].
 *
 * [description] is read by the planner when it decides what to pass, so it should say what the
 * value means, not what type it is. [example] pins down a format that prose conveys badly.
 */
data class ToolParam(
    val name: String,
    val description: String,
    val required: Boolean = true,
    val example: String? = null,
)

/**
 * What a tool reports back. [summary] is shown on the run's step frame — write it for someone
 * reading a failed run at 3am ("mower docked, battery 84%"), not for a log grep.
 *
 * A data class rather than a bare String so a tool can later return a structured value for
 * assertions without breaking every implementation.
 */
data class ToolResult(val summary: String)

internal fun ToolParam.toDto() = ToolParamDto(
    name = name,
    description = description,
    required = required,
    example = example,
)
