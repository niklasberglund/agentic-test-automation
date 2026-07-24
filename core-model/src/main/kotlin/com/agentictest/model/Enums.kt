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

@Serializable
enum class RunStatus {
    PASSED,
    FAILED,
    HEALED,
}
