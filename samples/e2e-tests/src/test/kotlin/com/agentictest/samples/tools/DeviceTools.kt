package com.agentictest.samples.tools

import com.agentictest.test.tools.AgenticTool
import com.agentictest.test.tools.ToolParam
import com.agentictest.test.tools.ToolResult
import java.util.concurrent.TimeUnit

/**
 * Sample domain tools, showing what the mechanism is for: actions the app under test cannot
 * perform on itself.
 *
 * These two go through `adb`, because that is the one out-of-band channel every project here
 * already has. A real suite's tools reach the thing the app *controls* — the mower's API, the
 * thermostat's cloud, the POS terminal — and would carry that vendor's SDK as a dependency of
 * this module. The shape is identical either way.
 *
 * Both are deliberately non-destructive. A sample that left someone's phone in airplane mode
 * when a test failed halfway through would be a poor introduction.
 */

/** Shared plumbing: run adb and hand back stdout, failing the step on anything unexpected. */
private fun adb(vararg args: String): String {
    val process = ProcessBuilder(listOf("adb") + args)
        .redirectErrorStream(true)
        .start()
    val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
    // A hung adb must not hang the suite: the step fails, the run reports, the next test runs.
    if (!process.waitFor(30, TimeUnit.SECONDS)) {
        process.destroyForcibly()
        throw IllegalStateException("adb ${args.joinToString(" ")} did not finish within 30s")
    }
    check(process.exitValue() == 0) {
        "adb ${args.joinToString(" ")} exited ${process.exitValue()}: ${output.take(500)}"
    }
    return output
}

/**
 * Battery level, which the app has no way to tell you and no way to change.
 *
 * The realistic use is a precondition: a test that asserts low-battery behaviour needs to know
 * what it is starting from. Takes no parameters, which makes it the minimal example of the SPI.
 */
class BatteryLevel : AgenticTool {
    override val ref = "device.battery_level"
    override val description =
        "read the phone's current battery percentage, for a step that needs to know the " +
            "charge level before or after acting"

    override fun invoke(args: Map<String, String>): ToolResult =
        ToolResult("battery at ${parseLevel(adb("shell", "dumpsys", "battery"))}%")

    companion object {
        /**
         * Pull `level:` out of a `dumpsys battery` dump.
         *
         * Split out from [invoke] so it can be tested without a phone: scraping another tool's
         * text output is the part of a tool like this that actually breaks, and it is the part
         * an end-to-end run is least able to tell you about — a wrong parse still returns a
         * plausible-looking string.
         *
         * `adb shell` returns CRLF line endings on some hosts and not others, hence the trim
         * per line rather than a match anchored on the raw text.
         */
        internal fun parseLevel(dump: String): Int {
            val raw = dump.lineSequence()
                .map { it.trim() }
                .firstOrNull { it.startsWith("level:") }
                ?.removePrefix("level:")?.trim()
                ?: throw IllegalStateException("no 'level:' line in dumpsys battery output")
            return raw.toIntOrNull()
                ?: throw IllegalStateException("battery level '$raw' is not a number")
        }
    }
}

/**
 * Open a deep link, which is how a real user arrives from an email or a push notification —
 * a path through the app that has no on-screen route and therefore no element to tap.
 *
 * The example of a tool with a required argument: the planner has to pull the URL out of the
 * Markdown and pass it by name, and [com.agentictest.backend.planner.PlanValidator] rejects the
 * plan if it doesn't.
 */
class OpenDeepLink : AgenticTool {
    override val ref = "device.deep_link"
    override val description =
        "open a URL on the phone as an incoming deep link, the way arriving from an email or " +
            "push notification would — use this when a step starts from a link rather than from " +
            "somewhere in the app's UI"

    override val parameters = listOf(
        ToolParam(
            name = "url",
            description = "the full URL to open, including its scheme",
            example = "mydemoapp://catalog/1",
        ),
    )

    override fun invoke(args: Map<String, String>): ToolResult {
        val url = args.getValue("url")
        val output = adb("shell", "am", "start", "-a", "android.intent.action.VIEW", "-d", url)
        // Belt and braces. On a Pixel 9 (API 35) an unresolvable intent exits non-zero, so the
        // check inside `adb` catches it — but `am start` has historically reported
        // "Error: Activity not started, unable to resolve Intent" on stdout while still exiting 0,
        // and a deep link that silently did nothing would pass the step and fail the next one.
        check(!output.contains("Error", ignoreCase = true)) { "am start refused '$url': $output" }
        return ToolResult("opened $url")
    }
}
