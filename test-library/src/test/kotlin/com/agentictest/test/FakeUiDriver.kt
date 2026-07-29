package com.agentictest.test

import com.agentictest.model.LocatorStrategy
import com.agentictest.test.driver.UiDriver
import com.agentictest.test.driver.UiElement

/** In-memory [UiDriver] for executor tests: locator values map to elements; some can be marked missing. */
class FakeUiDriver : UiDriver {
    private val elements = mutableMapOf<String, FakeUiElement>()
    val missing = mutableSetOf<String>()
    var resetCount = 0
        private set

    fun element(value: String): FakeUiElement = elements.getOrPut(value) { FakeUiElement(value) }

    override fun findOne(strategy: LocatorStrategy, value: String, timeoutMs: Long): UiElement? =
        if (value in missing) null else element(value)

    override fun pressBack() {}
    override fun hideKeyboard() {}
    override fun resetApp() { resetCount++ }

    /** Settable to null so a test can model a device that has stopped answering. */
    var screenshotBytes: ByteArray? = byteArrayOf(1, 2, 3)
    var pageSourceXml: String? = "<hierarchy/>"

    override fun screenshot(): ByteArray? = screenshotBytes
    override fun pageSource(): String? = pageSourceXml
}

class FakeUiElement(val id: String) : UiElement {
    var currentText: String = ""
    var enabled: Boolean = true
    val actions = mutableListOf<String>()

    override fun tap() { actions += "tap" }
    override fun setText(text: String) { currentText = text; actions += "set:$text" }
    override fun clear() { currentText = ""; actions += "clear" }
    override fun scrollIntoView() { actions += "scroll" }
    override fun readText(): String = currentText
    override fun isEnabled(): Boolean = enabled
}
