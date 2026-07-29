package com.agentictest.model

import kotlinx.serialization.Serializable

@Serializable
enum class ElementKind {
    BUTTON,
    INPUT,
    TEXT,
    IMAGE,
    CONTAINER,
    CHECKBOX,
    LINK,
    OTHER,
}

/** Locator strategies, most-preferred first. Priority ordering is stored per-locator. */
@Serializable
enum class LocatorStrategy {
    ACCESSIBILITY_ID,
    RESOURCE_ID,
    UIAUTOMATOR,
    XPATH,
    CLASS_NAME,
}

@Serializable
enum class ViewSource {
    CRAWLER,
    MANUAL,
}

@Serializable
enum class ViewStatus {
    ACTIVE,
    ARCHIVED,
}

@Serializable
enum class ElementStatus {
    ACTIVE,
    ARCHIVED,
}

@Serializable
enum class PlanStatus {
    ACTIVE,
    INVALIDATED,
    FAILED,
}

/**
 * A run either did what the plan said or it didn't. There is no third outcome:
 * plans are not re-planned at runtime, so a failure is a failure until a human
 * changes the Markdown or the repository.
 */
@Serializable
enum class RunStatus {
    PASSED,
    FAILED,
}
