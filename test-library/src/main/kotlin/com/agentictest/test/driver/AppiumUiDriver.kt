package com.agentictest.test.driver

import com.agentictest.model.LocatorStrategy
import io.appium.java_client.AppiumBy
import io.appium.java_client.android.AndroidDriver
import io.appium.java_client.android.options.UiAutomator2Options
import org.openqa.selenium.By
import org.openqa.selenium.OutputType
import org.openqa.selenium.TimeoutException
import org.openqa.selenium.WebElement
import org.openqa.selenium.support.ui.ExpectedConditions
import org.openqa.selenium.support.ui.WebDriverWait
import java.net.URI
import java.time.Duration

/** The M1 Appium-backed [UiDriver]. Compile-checked here; exercised on a device in the E2E. */
class AppiumUiDriver(
    private val driver: AndroidDriver,
    private val appPackage: String?,
) : UiDriver {

    override fun findOne(strategy: LocatorStrategy, value: String, timeoutMs: Long): UiElement? {
        val by = toBy(strategy, value)
        return try {
            val wait = WebDriverWait(driver, Duration.ofMillis(timeoutMs))
            val el = wait.until(ExpectedConditions.presenceOfElementLocated(by))
            AppiumUiElement(el)
        } catch (_: TimeoutException) {
            null
        }
    }

    override fun pressBack() {
        driver.navigate().back()
    }

    override fun hideKeyboard() {
        runCatching { driver.hideKeyboard() }
    }

    override fun resetApp() {
        val pkg = appPackage ?: return
        runCatching { driver.terminateApp(pkg) }
        driver.activateApp(pkg)
    }

    // Both swallow everything: they run while a test is already failing, and a dead session
    // here must surface as "no diagnostic" rather than masking the real failure.
    override fun screenshot(): ByteArray? =
        runCatching { driver.getScreenshotAs(OutputType.BYTES) }.getOrNull()

    override fun pageSource(): String? =
        runCatching { driver.pageSource }.getOrNull()

    private fun toBy(strategy: LocatorStrategy, value: String): By = when (strategy) {
        LocatorStrategy.ACCESSIBILITY_ID -> AppiumBy.accessibilityId(value)
        LocatorStrategy.RESOURCE_ID -> AppiumBy.id(value)
        LocatorStrategy.UIAUTOMATOR -> AppiumBy.androidUIAutomator(value)
        LocatorStrategy.XPATH -> AppiumBy.xpath(value)
        LocatorStrategy.CLASS_NAME -> By.className(value)
    }

    private class AppiumUiElement(private val el: WebElement) : UiElement {
        override fun tap() = el.click()
        override fun setText(text: String) {
            el.clear()
            el.sendKeys(text)
        }
        override fun clear() = el.clear()
        override fun scrollIntoView() {
            // M1: rely on the element already being present; gesture-based scrolling is deferred.
        }
        override fun readText(): String = el.text ?: ""
        override fun isEnabled(): Boolean = el.isEnabled
    }

    companion object {
        fun connect(appiumUrl: String, capabilities: Map<String, String>): AppiumUiDriver {
            val options = UiAutomator2Options()
                .setPlatformName("Android")
                .setAutomationName("UiAutomator2")
                .setNoReset(true)
            capabilities.forEach { (k, v) -> options.setCapability(k, v) }
            val driver = AndroidDriver(URI(appiumUrl).toURL(), options)
            return AppiumUiDriver(driver, capabilities["appPackage"])
        }

        fun quit(uiDriver: AppiumUiDriver) = uiDriver.driver.quit()
    }
}
