package com.agentictest.backend.planner

/** Bump when the planner prompt changes; participates in the cache key so old plans invalidate. */
const val PROMPT_VERSION: String = "p1"

/** The three prompt pieces handed to a [ClaudeClient]; the first two form the cached prefix. */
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

    fun context(nlName: String, nlSteps: List<String>, repoContext: String, validationFeedback: String? = null) =
        PlanPromptContext(
            systemInstructions = SYSTEM_INSTRUCTIONS,
            repoContext = repoContext,
            userPrompt = userPrompt(nlName, nlSteps, validationFeedback),
        )
}
