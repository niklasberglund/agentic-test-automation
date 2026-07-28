package com.agentictest.backend.naming

import com.agentictest.model.SnapshotElement
import com.agentictest.model.SnapshotManifest
import com.agentictest.model.TokenUsage
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.models.messages.Base64ImageSource
import com.anthropic.models.messages.ContentBlockParam
import com.anthropic.models.messages.ImageBlockParam
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.TextBlockParam
import com.anthropic.models.messages.ThinkingConfigAdaptive
import java.util.Base64

/**
 * Names a captured screen with Claude, given the element table and the screenshot.
 *
 * The screenshot is what makes this worth an API call: the page source knows a node is a
 * clickable `TextView` at (48, 1290), and only the picture knows it is the "forgot your
 * password?" link under the sign-in button. Structured output ([ScreenNamesPojo]) means
 * the response can't arrive as prose that needs parsing.
 *
 * Failure is never propagated — see [ElementNamer]. A capture that lands with `element_N`
 * names is a curation chore; a capture that doesn't land at all is a trip back to the
 * device.
 */
class AnthropicElementNamer(
    private val client: com.anthropic.client.AnthropicClient,
    private val model: String = "claude-opus-5",
    private val maxTokens: Long = 8000L,
) : ElementNamer {

    override fun name(manifest: SnapshotManifest, screenshotPng: ByteArray?): NamedManifest {
        if (manifest.elements.isEmpty()) return NamedManifest(manifest)
        return try {
            val (names, usage) = requestNames(manifest, screenshotPng)
            NamedManifest(apply(manifest, names), usage)
        } catch (e: Exception) {
            logger.warn("element naming failed for '{}', keeping generated names: {}", manifest.suggestedSlug, e.message)
            // No usage: the caller reports what the operator was billed for, and a call
            // that never produced a usable answer isn't something to show them a number for.
            NamedManifest(manifest)
        }
    }

    private fun requestNames(manifest: SnapshotManifest, screenshotPng: ByteArray?): Pair<ScreenNamesPojo, TokenUsage> {
        val content = buildList {
            if (screenshotPng != null) {
                add(
                    ContentBlockParam.ofImage(
                        ImageBlockParam.builder()
                            .source(
                                Base64ImageSource.builder()
                                    .mediaType(Base64ImageSource.MediaType.IMAGE_PNG)
                                    .data(Base64.getEncoder().encodeToString(screenshotPng))
                                    .build(),
                            )
                            .build(),
                    ),
                )
            }
            add(ContentBlockParam.ofText(TextBlockParam.builder().text(userPrompt(manifest)).build()))
        }

        val params = MessageCreateParams.builder()
            .model(model)
            .maxTokens(maxTokens)
            .thinking(ThinkingConfigAdaptive.builder().build())
            .system(SYSTEM_PROMPT)
            .outputConfig(ScreenNamesPojo::class.java)
            .addUserMessageOfBlockParams(content)
            .build()

        val message = client.messages().create(params)
        val usage = TokenUsage(
            inputTokens = message.usage().inputTokens(),
            outputTokens = message.usage().outputTokens(),
            cacheReadTokens = message.usage().cacheReadInputTokens().orElse(0L),
            cacheCreationTokens = message.usage().cacheCreationInputTokens().orElse(0L),
        )
        logger.info(
            "naming call: model={} elements={} inputTokens={} outputTokens={}",
            model,
            manifest.elements.size,
            usage.inputTokens,
            usage.outputTokens,
        )

        val names: ScreenNamesPojo = message.content().stream()
            .flatMap { it.text().stream() }
            .map { it.text() }
            .findFirst()
            .orElseThrow { IllegalStateException("namer returned no structured output") }
        return names to usage
    }

    /**
     * Names are matched back by index rather than by order, because a model that skips or
     * repeats an entry must not shift every subsequent element's name onto the wrong one.
     * An element the model didn't name keeps what the crawler gave it.
     */
    private fun apply(manifest: SnapshotManifest, names: ScreenNamesPojo): SnapshotManifest {
        val byIndex = (names.elements ?: emptyList())
            .filter { it.index in manifest.elements.indices }
            .associateBy { it.index }

        val elements = manifest.elements.mapIndexed { index, element ->
            val proposed = byIndex[index] ?: return@mapIndexed element
            element.copy(
                slug = slugify(proposed.slug.orEmpty()),
                description = proposed.description?.takeIf { it.isNotBlank() } ?: element.description,
            )
        }
        return manifest.copy(
            elements = elements,
            viewDescription = names.viewDescription?.takeIf { it.isNotBlank() } ?: manifest.viewDescription,
        )
    }

    /**
     * The prompt asks for lower_snake_case, but a slug is half of a `view.element` ref in
     * the plan DSL — so normalise rather than trust. A name that survives this as blank
     * falls back to `element_N` at ingest.
     */
    private fun slugify(raw: String): String =
        raw.trim().lowercase()
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .take(MAX_SLUG_LENGTH)
            .trim('_')

    /**
     * One line per element, indexed. Locators are included because a `resource-id` is
     * often the developer's own name for the thing and the best hint available; bounds
     * are what tie a row to a region of the screenshot.
     */
    private fun userPrompt(manifest: SnapshotManifest): String = buildString {
        appendLine("SCREEN: ${manifest.suggestedSlug}")
        appendLine()
        appendLine("ELEMENTS")
        manifest.elements.forEachIndexed { index, element ->
            append(index).append("\t").append(element.kind).append("\t").append(element.description)
            element.boundingBox?.let { append("\tat ${it.x},${it.y} ${it.width}x${it.height}") }
            element.locators.firstOrNull()?.let { append("\t${it.strategy}=${it.value}") }
            appendLine()
        }
    }

    companion object {
        private const val MAX_SLUG_LENGTH = 40
        private val logger = org.slf4j.LoggerFactory.getLogger(AnthropicElementNamer::class.java)

        private val SYSTEM_PROMPT = """
            You name the elements of a mobile app screen so that automated tests can refer to them.

            You are given a screenshot of the screen and a table of the elements extracted from
            its view hierarchy: index, kind, a mechanical description (widget class and any label),
            bounds in device pixels, and a locator. Use the screenshot to work out what each row
            actually is to a person using the app — the hierarchy alone cannot tell a primary
            action from a secondary one, and text baked into an image does not appear in it at all.

            A name is used as `screen.element` in a test plan, so it has to read as the thing
            itself: `sign_in_button`, `email_field`, `terms_checkbox`, `error_banner`. Names must be
            unique within the screen; when two elements genuinely are alike, distinguish them by
            what they act on rather than by number where you can.

            Name every element in the table, including ones whose purpose you are unsure of — a
            rough name is more useful than `element_7`. Where you are guessing, say so in the
            element's description rather than inventing a confident name.
        """.trimIndent()
    }
}

/**
 * Builds the namer from the environment. Returns [ElementNamer.NOOP] — leaving captures
 * named `element_N` — when there is no `ANTHROPIC_API_KEY`, so the backend still runs for
 * everything that isn't the planner. `ELEMENT_NAMING=false` opts out with a key present.
 */
fun buildElementNamer(): ElementNamer {
    if (System.getenv("ELEMENT_NAMING") == "false") return ElementNamer.NOOP
    if (System.getenv("ANTHROPIC_API_KEY").isNullOrBlank()) return ElementNamer.NOOP
    return AnthropicElementNamer(AnthropicOkHttpClient.fromEnv())
}
