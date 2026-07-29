package com.agentictest.test.driver

import com.agentictest.model.LocatorStrategy

/**
 * The one M1 driver interface (Appium is the only implementation). Extracted to a first-class SPI
 * in M4 for multi-platform. The executor talks only to this; tests can supply a fake.
 */
interface UiDriver {
    /** Locate a single element by one strategy, waiting up to [timeoutMs]. Null if not found in time. */
    fun findOne(strategy: LocatorStrategy, value: String, timeoutMs: Long): UiElement?

    fun pressBack()
    fun hideKeyboard()

    /** Reset the app to a clean state between tests (terminate + activate). */
    fun resetApp()

    /**
     * What the screen actually looked like, for the failure report. Both are **nullable and must
     * never throw**: they are called while a test is already failing, often because the device or
     * driver is unhealthy, and losing the diagnostic must not replace the real failure with a
     * capture failure. Null means "could not look", which the UI shows as an unavailable frame.
     */
    fun screenshot(): ByteArray?

    fun pageSource(): String?
}

/** A located on-screen element. Being returned by [UiDriver.findOne] implies it is present. */
interface UiElement {
    fun tap()
    fun setText(text: String)
    fun clear()
    fun scrollIntoView()
    fun readText(): String
    fun isEnabled(): Boolean
}
