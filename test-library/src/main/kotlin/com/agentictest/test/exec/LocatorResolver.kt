package com.agentictest.test.exec

import com.agentictest.model.LocatorDto
import com.agentictest.model.ResolvedElement
import com.agentictest.test.driver.UiDriver
import com.agentictest.test.driver.UiElement

/** Tries an element's locators in priority order (primary gets a longer wait) and reports which worked. */
class LocatorResolver(
    private val driver: UiDriver,
    private val primaryTimeoutMs: Long = 5_000,
    private val fallbackTimeoutMs: Long = 2_000,
) {
    data class Resolution(val element: UiElement, val locator: LocatorDto)

    fun resolve(resolved: ResolvedElement): Resolution? {
        resolved.locators.forEachIndexed { index, locator ->
            val timeout = if (index == 0) primaryTimeoutMs else fallbackTimeoutMs
            val element = driver.findOne(locator.strategy, locator.value, timeout)
            if (element != null) return Resolution(element, locator)
        }
        return null
    }

    /** Short-timeout presence probe used for NOT_VISIBLE assertions. */
    fun isPresent(resolved: ResolvedElement, timeoutMs: Long = 1_000): Boolean =
        resolved.locators.any { driver.findOne(it.strategy, it.value, timeoutMs) != null }
}
