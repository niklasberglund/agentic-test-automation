package com.agentictest.crawler.cli

import com.agentictest.crawler.BackendClient
import com.agentictest.crawler.ScreenCapture
import com.agentictest.crawler.slugify
import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.subcommands
import com.github.ajalt.clikt.core.main
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.options.prompt
import com.github.ajalt.clikt.parameters.options.required
import io.appium.java_client.android.AndroidDriver
import io.appium.java_client.android.options.UiAutomator2Options
import kotlinx.coroutines.runBlocking
import org.openqa.selenium.OutputType
import java.net.URI

class Crawl : CliktCommand() {
    override fun run() = Unit
}

/**
 * `crawl snapshot` — attach to the app running on the emulator/device via Appium, capture the
 * current screen (page source + screenshot), extract elements + fingerprint, and upload to the
 * backend. Backend dedups by fingerprint. Elements arrive unnamed; naming happens in the web UI.
 */
class Snapshot : CliktCommand() {
    private val backendUrl by option("--backend-url", help = "Backend base URL").default("http://localhost:8080")
    private val appiumUrl by option("--appium-url", help = "Appium server URL").default("http://127.0.0.1:4723")
    private val appName by option("--app", help = "App name in the repository").required()
    private val appVersion by option("--app-version", help = "App version label under test").required()
    private val viewName by option("--view-name", help = "Suggested slug for this screen").prompt("View name")

    override fun run() = runBlocking {
        val options = UiAutomator2Options()
            .setPlatformName("Android")
            .setAutomationName("UiAutomator2")
            .setNoReset(true)
        val driver = AndroidDriver(URI(appiumUrl).toURL(), options)
        try {
            val xml = driver.pageSource ?: error("Appium returned no page source")
            val png = driver.getScreenshotAs(OutputType.BYTES)
            val manifest = ScreenCapture.buildManifest(xml, slugify(viewName))
            echo("captured ${manifest.elements.size} elements; fingerprint ${manifest.fingerprint.take(12)}…")

            BackendClient(backendUrl).use { client ->
                val app = client.createApp(appName, "android")
                val version = client.createVersion(app.id, appVersion)
                val result = client.uploadSnapshot(version.id, manifest, png, xml.toByteArray())
                echo(
                    if (result.created) {
                        "created new view ${result.viewId} — open the web UI to name it and its elements."
                    } else {
                        // A re-capture is no longer a no-op: it adds whatever this capture
                        // saw and the view had not, which is how a screen gets captured in
                        // more than one state.
                        "deduped into existing view ${result.viewId} — " +
                            if (result.elementsAdded > 0) {
                                "added ${result.elementsAdded} newly-revealed element(s)."
                            } else {
                                "no elements it had not already seen."
                            }
                    },
                )
                // The terminal's answer to the web UI's toast: naming is a billed call, so
                // report it where it was spent. Absent when nothing reached the model.
                val usage = result.tokenUsage
                if (usage != null) {
                    echo("naming used ${usage.inputTokens} input / ${usage.outputTokens} output tokens")
                }
            }
        } finally {
            driver.quit()
        }
    }
}

fun main(args: Array<String>) = Crawl().subcommands(Snapshot()).main(args)
