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
