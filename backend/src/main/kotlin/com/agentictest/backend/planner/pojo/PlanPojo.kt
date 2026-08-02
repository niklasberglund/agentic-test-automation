package com.agentictest.backend.planner.pojo

import com.agentictest.model.Action
import com.agentictest.model.AssertionKind
import com.fasterxml.jackson.annotation.JsonClassDescription
import com.fasterxml.jackson.annotation.JsonPropertyDescription

/**
 * Jackson mirror of the Plan JSON DSL, used only as the structured-output target of the
 * Anthropic call: the SDK derives the JSON schema from this class, so the
 * [JsonPropertyDescription] text below *is* the DSL spec as expressed to Claude.
 *
 * The canonical types live in `:core-model` ([com.agentictest.model.Plan]); the backend maps
 * POJO -> DTO in [com.agentictest.backend.planner.OpenRouterPlannerClient]. Kept separate so
 * `:core-model` stays free of Jackson and the wire contract is not driven by prompt wording.
 *
 * Fields are nullable `var`s with a no-arg constructor because Jackson instantiates and
 * populates them reflectively.
 */
@JsonClassDescription("A deterministic UI test plan: an ordered list of executable steps.")
class PlanPojo {
    @JsonPropertyDescription(
        "The ordered steps to execute. One step per discrete instruction, in the order given.",
    )
    var steps: List<PlanStepPojo>? = null
}

@JsonClassDescription("A single executable step of the plan.")
class PlanStepPojo {
    @JsonPropertyDescription("Stable step id, sequential: 's1', 's2', 's3', ...")
    var id: String? = null

    @JsonPropertyDescription("Short human-readable summary of what this step does, e.g. 'enter username'.")
    var description: String? = null

    @JsonPropertyDescription(
        "The action to perform. TAP, TYPE_TEXT, CLEAR_TEXT, SCROLL_TO, SWIPE, PRESS_BACK, " +
            "HIDE_KEYBOARD, WAIT_FOR_VIEW, ASSERT, or CALL_TOOL.",
    )
    var action: Action = Action.TAP

    @JsonPropertyDescription(
        "The element this step acts on. MUST be an exact `view.element` slug from the ELEMENT " +
            "REPOSITORY; never invent one. Omit for PRESS_BACK, HIDE_KEYBOARD, and ASSERT " +
            "(ASSERT carries its own target inside `assertion`).",
    )
    var targetElementRef: String? = null

    @JsonPropertyDescription(
        "The literal text to type. Required for TYPE_TEXT, omitted otherwise. Use the exact " +
            "value quoted in the test steps.",
    )
    var inputData: String? = null

    // No @JsonPropertyDescription here: on a nested-object property Jackson emits the description
    // as a second `allOf` branch, and the SDK's schema validator requires exactly one of
    // `type`/`anyOf`/`$ref` per property — it rejects `allOf` outright, before the request is sent.
    // The wording lives on AssertionPojo's @JsonClassDescription instead, which inlines cleanly.
    var assertion: AssertionPojo? = null

    @JsonPropertyDescription(
        "Slug of the view the app should be on after this step. Set it on navigation steps when " +
            "the repository makes the destination clear; omit otherwise.",
    )
    var expectedViewAfter: String? = null

    @JsonPropertyDescription(
        "The domain tool this step invokes. Required for CALL_TOOL, omitted for every other " +
            "action. MUST be an exact `namespace.tool` ref from the DOMAIN TOOLS manifest; never " +
            "invent one. A CALL_TOOL step has no targetElementRef — a tool acts outside the app's UI.",
    )
    var toolRef: String? = null

    // A list of name/value pairs rather than a map: an open-ended object becomes an
    // `additionalProperties` schema, which the SDK's structured-output validator will not accept.
    // Mapped to `PlanStep.toolArgs` in OpenRouterPlannerClient.
    var toolArgs: List<ToolArgPojo>? = null
}

@JsonClassDescription(
    "One argument to a CALL_TOOL step's tool. Supply every required parameter of the tool, " +
        "using its exact parameter name; never pass a name the tool does not declare.",
)
class ToolArgPojo {
    @JsonPropertyDescription("The tool parameter's exact name, as listed in DOMAIN TOOLS.")
    var name: String? = null

    @JsonPropertyDescription("The value to pass, as a string.")
    var value: String? = null
}

@JsonClassDescription(
    "The check performed by an ASSERT step. Required for ASSERT, omitted for every other action.",
)
class AssertionPojo {
    @JsonPropertyDescription(
        "What to check: VISIBLE, NOT_VISIBLE, TEXT_EQUALS, TEXT_CONTAINS, or ENABLED.",
    )
    var kind: AssertionKind = AssertionKind.VISIBLE

    @JsonPropertyDescription(
        "The element to check. MUST be an exact `view.element` slug from the ELEMENT REPOSITORY.",
    )
    var targetElementRef: String? = null

    @JsonPropertyDescription(
        "The expected text. Required for TEXT_EQUALS and TEXT_CONTAINS, omitted for the others.",
    )
    var expected: String? = null
}
