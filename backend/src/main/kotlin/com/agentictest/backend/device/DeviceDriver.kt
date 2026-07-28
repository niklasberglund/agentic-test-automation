package com.agentictest.backend.device

import com.agentictest.model.CreateDeviceSessionRequest
import io.appium.java_client.android.AndroidDriver
import io.appium.java_client.android.options.UiAutomator2Options
import org.openqa.selenium.OutputType
import org.slf4j.LoggerFactory
import java.net.URI

/** Raised for anything the operator can act on: Appium down, device gone, session dead. */
class DeviceSessionException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/**
 * The two things a capture needs from a live device, behind an interface so the session
 * service can be tested without an emulator in the loop.
 */
interface DeviceDriver {
    val platformName: String
    val deviceName: String?

    fun pageSource(): String
    fun screenshotPng(): ByteArray
    fun quit()
}

fun interface DeviceDriverFactory {
    fun open(request: CreateDeviceSessionRequest): DeviceDriver

    /** Release anything the factory owns beyond individual drivers. */
    fun shutdown() {}
}

/**
 * UiAutomator2 only, matching what `crawl snapshot` can drive today. `noReset` is what
 * makes attaching to an app the operator already navigated by hand non-destructive.
 */
class AppiumDeviceDriverFactory(
    private val serverManager: AppiumServerManager = AppiumServerManager(),
) : DeviceDriverFactory {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun open(request: CreateDeviceSessionRequest): DeviceDriver {
        // Starts a local server if nothing is listening yet, so the operator never has
        // to keep `appium` running in a spare terminal. Also means that by the time the
        // driver call below fails, the server is definitely not the cause — which is
        // what makes the error message worth trusting.
        serverManager.ensureRunning(request.appiumUrl)

        val options = UiAutomator2Options()
            .setPlatformName("Android")
            .setAutomationName("UiAutomator2")
            .setNoReset(true)
        request.appPackage?.let { options.setAppPackage(it) }
        request.appActivity?.let { options.setAppActivity(it) }

        val driver = try {
            AndroidDriver(URI(request.appiumUrl).toURL(), options)
        } catch (e: Exception) {
            log.warn("Appium session at {} failed to open", request.appiumUrl, e)
            throw DeviceSessionException(
                "Appium at ${request.appiumUrl} refused the session: ${describe(e)}. " +
                    "Check that the device shows up in `adb devices` as `device` — " +
                    "`unauthorized` means the USB-debugging prompt on the phone is " +
                    "still waiting to be accepted.",
                e,
            )
        }
        return AppiumDeviceDriver(driver)
    }

    override fun shutdown() = serverManager.stop()

    /**
     * Selenium messages carry host/build/capability dumps and often a trailing "null"
     * where the cause would be; keep the first line and drop that filler.
     */
    private fun describe(e: Exception): String {
        val first = e.message?.lineSequence()?.firstOrNull()?.trim().orEmpty()
        val cleaned = first.removeSuffix("null").trim()
        return cleaned.ifEmpty { e::class.simpleName ?: "unknown error" }
    }
}

private class AppiumDeviceDriver(private val driver: AndroidDriver) : DeviceDriver {
    override val platformName: String = driver.capabilities.getCapability("platformName")?.toString() ?: "Android"
    override val deviceName: String? = driver.capabilities.getCapability("deviceName")?.toString()

    override fun pageSource(): String =
        driver.pageSource ?: throw DeviceSessionException("Appium returned no page source")

    override fun screenshotPng(): ByteArray = driver.getScreenshotAs(OutputType.BYTES)

    override fun quit() = driver.quit()
}
