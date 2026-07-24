package com.agentictest.backend.repo

import com.agentictest.model.ElementKind
import com.agentictest.model.LocatorDto

/** Curated, ACTIVE-only view of the repository for one app version — the planner's grounding context. */
data class RepoView(
    val slug: String,
    val description: String,
    val elements: List<RepoElement>,
)

data class RepoElement(
    /** Fully-qualified `view.element` slug used in the plan DSL. */
    val ref: String,
    val slug: String,
    val description: String,
    val kind: ElementKind,
    val locators: List<LocatorDto>,
)
