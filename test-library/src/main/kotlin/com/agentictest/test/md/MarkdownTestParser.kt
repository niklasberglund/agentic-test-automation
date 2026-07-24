package com.agentictest.test.md

import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.Heading
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.Text
import org.commonmark.parser.Parser
import org.yaml.snakeyaml.Yaml
import java.nio.file.Path
import kotlin.io.path.name
import kotlin.io.path.readText

/** A parsed `*.test.md` file. `steps` run first, then `verifySteps` (assertions). */
data class ParsedTest(
    val testKey: String,
    val name: String,
    val steps: List<String>,
    val verifySteps: List<String>,
    val tags: List<String>,
    val sourceFile: String,
) {
    /** All NL lines handed to the planner, with verifications marked so it emits assertions. */
    fun nlSteps(): List<String> = steps + verifySteps.map { "Verify that $it" }
}

class MarkdownParseException(message: String) : RuntimeException(message)

object MarkdownTestParser {

    private val VERIFY_HEADINGS = setOf("verify", "then", "expect", "assertions", "assert")
    private val parser: Parser = Parser.builder().build()

    fun parseFile(path: Path): ParsedTest = parse(path.readText(), path.name)

    fun parse(markdown: String, sourceName: String): ParsedTest {
        val (frontMatter, body) = splitFrontMatter(markdown)
        val tags = parseTags(frontMatter, sourceName)

        val document = parser.parse(body)
        var name: String? = null
        val steps = mutableListOf<String>()
        val verify = mutableListOf<String>()
        var section = Section.STEPS

        var node: Node? = document.firstChild
        while (node != null) {
            when (node) {
                is Heading -> {
                    val text = collectText(node)
                    if (node.level == 1) {
                        if (name == null) name = text
                    } else {
                        section = if (text.trim().lowercase() in VERIFY_HEADINGS) Section.VERIFY else Section.STEPS
                    }
                }
                is BulletList, is OrderedList -> {
                    collectListItems(node).forEach { item ->
                        if (section == Section.VERIFY) verify += item else steps += item
                    }
                }
            }
            node = node.next
        }

        val resolvedName = name?.takeIf { it.isNotBlank() }
            ?: throw MarkdownParseException("$sourceName: missing H1 title")
        if (steps.isEmpty() && verify.isEmpty()) {
            throw MarkdownParseException("$sourceName: no steps or verifications found")
        }
        return ParsedTest(
            testKey = slugify(resolvedName),
            name = resolvedName,
            steps = steps,
            verifySteps = verify,
            tags = tags,
            sourceFile = sourceName,
        )
    }

    private enum class Section { STEPS, VERIFY }

    private fun collectListItems(list: Node): List<String> {
        val items = mutableListOf<String>()
        var child = list.firstChild
        while (child != null) {
            if (child is ListItem) {
                val text = collectText(child).trim()
                if (text.isNotEmpty()) items += text
            }
            child = child.next
        }
        return items
    }

    private fun collectText(node: Node): String {
        val sb = StringBuilder()
        fun walk(n: Node?) {
            var cur = n
            while (cur != null) {
                when (cur) {
                    is Text -> sb.append(cur.literal)
                    is Code -> sb.append(cur.literal)
                }
                walk(cur.firstChild)
                cur = cur.next
            }
        }
        walk(node.firstChild)
        return sb.toString()
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseTags(frontMatter: String?, sourceName: String): List<String> {
        if (frontMatter == null) return emptyList()
        val map = Yaml().load<Any?>(frontMatter) as? Map<String, Any?> ?: return emptyList()
        map.keys.forEach { key ->
            if (key == "app" || key == "appVersion") {
                throw MarkdownParseException("$sourceName: front-matter key '$key' is not supported in M1 (single app; version comes from run config)")
            }
        }
        return when (val raw = map["tags"]) {
            is List<*> -> raw.filterNotNull().map { it.toString() }
            is String -> raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            else -> emptyList()
        }
    }

    /** Extracts a leading `---`-delimited YAML block, if present. Returns (frontMatter?, body). */
    private fun splitFrontMatter(markdown: String): Pair<String?, String> {
        val normalized = markdown.replace("\r\n", "\n")
        if (!normalized.startsWith("---\n")) return null to normalized
        val end = normalized.indexOf("\n---", startIndex = 3)
        if (end < 0) return null to normalized
        val front = normalized.substring(4, end)
        val bodyStart = normalized.indexOf('\n', end + 1)
        val body = if (bodyStart < 0) "" else normalized.substring(bodyStart + 1)
        return front to body
    }

    fun slugify(name: String): String =
        name.trim().lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .ifBlank { "test" }
}
