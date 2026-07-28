package com.agentictest.backend.naming

import com.fasterxml.jackson.annotation.JsonClassDescription
import com.fasterxml.jackson.annotation.JsonPropertyDescription

/**
 * Jackson mirror of the naming response, used only as the structured-output target of the
 * Anthropic call — the SDK derives the JSON schema from this class, so the
 * [JsonPropertyDescription] text below *is* the spec as expressed to Claude.
 *
 * Same split as [com.agentictest.backend.planner.pojo.PlanPojo]: `:core-model` stays free
 * of Jackson, and the wire contract isn't driven by prompt wording. Fields are nullable
 * `var`s with a no-arg constructor because Jackson populates them reflectively.
 */
@JsonClassDescription("Names for the elements of one captured app screen.")
class ScreenNamesPojo {
    @JsonPropertyDescription(
        "One entry per element in the ELEMENTS table, in the same order. Return every " +
            "element exactly once, including ones you are unsure about.",
    )
    var elements: List<ElementNamePojo>? = null

    @JsonPropertyDescription(
        "What this screen is and what it is for, in one sentence. Written for someone " +
            "deciding whether a test step belongs on this screen, e.g. 'the sign-in " +
            "screen: email and password entry, with a link to password recovery'.",
    )
    var viewDescription: String? = null
}

@JsonClassDescription("The proposed name for a single element.")
class ElementNamePojo {
    @JsonPropertyDescription("The element's 0-based index, exactly as given in the ELEMENTS table.")
    var index: Int = -1

    @JsonPropertyDescription(
        "lower_snake_case name for this element, unique within the screen. Name it for " +
            "what it is to a person using the app, not for its widget class or its " +
            "position: 'sign_in_button', 'email_field', 'forgot_password_link'. Do not " +
            "include the screen name — it is already the other half of the reference. " +
            "Keep it under 40 characters.",
    )
    var slug: String? = null

    @JsonPropertyDescription(
        "What this element is for, in a short phrase, or an empty string when the slug " +
            "already says everything. This is only read to tell similar elements apart, " +
            "so write it when there is a real ambiguity to resolve.",
    )
    var description: String? = null
}
