package com.agentictest.backend.planner

/**
 * Bump when the planner prompt changes; participates in the cache key so old plans invalidate.
 *
 * This is the base version. The effective one also records whether the DOMAIN TOOLS section was
 * present — see [PlanPromptBuilder.promptVersion].
 */
const val PROMPT_VERSION: String = "p1"

/** The three prompt pieces handed to a [PlannerModelClient]; the first two form the cached prefix. */
data class PlanPromptContext(
    val systemInstructions: String,
    val repoContext: String,
    val userPrompt: String,
)

object PlanPromptBuilder {

    val SYSTEM_INSTRUCTIONS: String = """
        You are a UI test planner. You are given a natural-language test (a name and a list of
        steps) and an ELEMENT REPOSITORY describing the screens and elements of a mobile app.

        Produce a deterministic execution plan as a list of steps. Rules:
        - Every element you target MUST be referenced by an exact `view.element` ref from the
          ELEMENT REPOSITORY. Never invent a ref that is not listed.
        - Use TYPE_TEXT only on elements whose kind is INPUT.
        - Map "verify"/assertion instructions to ASSERT steps (or WAIT_FOR_VIEW when the intent is
          to wait for a screen to appear).
        - Keep the plan minimal: one action per discrete instruction, in order.
        - Set expectedViewAfter to the view slug the app should be on after a navigation step, when
          the repository makes it clear.
    """.trimIndent()

    /**
     * Appended only when the suite registered tools, which keeps the prompt for a suite without
     * them byte-for-byte what it has always been — no prompt-cache miss, and no forced re-plan of
     * every stored test the day tools shipped.
     */
    private val TOOL_INSTRUCTIONS: String = """

        You are also given a DOMAIN TOOLS manifest: actions the test suite provides that happen
        outside the app's UI, such as commanding hardware the app controls or seeding a backend.
        - Map an instruction to CALL_TOOL only when the app's own UI cannot carry it out. Anything
          a person could do by touching the screen is a UI step, not a tool call.
        - Every tool you call MUST be an exact ref from the manifest, with `toolArgs` naming only
          that tool's declared parameters. Supply all of its required ones.
        - A CALL_TOOL step has no targetElementRef.
    """.trimIndent()

    fun systemInstructions(hasTools: Boolean): String =
        if (hasTools) SYSTEM_INSTRUCTIONS + "\n" + TOOL_INSTRUCTIONS else SYSTEM_INSTRUCTIONS

    /**
     * The prompt version that goes into the cache key. Deliberately a *boolean* distinction and
     * not a digest of the manifest: whether the model was told tools exist changes the plan it
     * would write, but registering a second tool does not invalidate the mapping the first one
     * already has. Hashing the whole manifest here would repeat the `repoFingerprint` mistake —
     * one new tool would miss the cache for every test in the suite. Whether an *individual*
     * plan's tools moved is `PlanDependencies`' job.
     */
    fun promptVersion(hasTools: Boolean): String = if (hasTools) "${PROMPT_VERSION}t" else PROMPT_VERSION

    fun userPrompt(nlName: String, nlSteps: List<String>, validationFeedback: String?): String = buildString {
        appendLine("TEST NAME: $nlName")
        appendLine("STEPS:")
        nlSteps.forEachIndexed { i, s -> appendLine("${i + 1}. $s") }
        if (validationFeedback != null) {
            appendLine()
            appendLine("Your previous attempt was invalid. Fix these problems and try again:")
            appendLine(validationFeedback)
        }
    }

    fun context(
        nlName: String,
        nlSteps: List<String>,
        repoContext: String,
        validationFeedback: String? = null,
        hasTools: Boolean = false,
    ) = PlanPromptContext(
        systemInstructions = systemInstructions(hasTools),
        repoContext = repoContext,
        userPrompt = userPrompt(nlName, nlSteps, validationFeedback),
    )
}
