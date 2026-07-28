package com.agentictest.crawler

/**
 * Suggested view/element slugs come from humans typing a screen name, so they get
 * normalised the same way whichever entry point produced them — `crawl snapshot` or
 * an interactive capture from the web UI.
 */
fun slugify(name: String): String =
    name.trim().lowercase()
        .replace(Regex("[^a-z0-9]+"), "_")
        .trim('_')
        .ifBlank { "screen" }
