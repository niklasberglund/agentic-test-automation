package com.agentictest.samples.tools

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * The device-free half of the sample tools: scraping `dumpsys` output.
 *
 * Worth a test precisely because an end-to-end run cannot check it. A misparse still hands back
 * a plausible-looking `ToolResult`, so the run goes green while the number is wrong — the one
 * failure mode a tool step has no screenshot to catch.
 */
class DeviceToolsTest {

    /** Trimmed from real `adb shell dumpsys battery` output. */
    private val dump = """
        Current Battery Service state:
          AC powered: false
          USB powered: true
          Max charging current: 500000
          status: 2
          health: 2
          present: true
          level: 84
          scale: 100
          voltage: 4201
          temperature: 298
          technology: Li-ion
          Capacity level: 5
    """.trimIndent()

    @Test
    fun `reads the level out of a dumpsys battery dump`() {
        assertEquals(84, BatteryLevel.parseLevel(dump))
    }

    /** `adb shell` gives CRLF on some hosts and LF on others; the same code has to take both. */
    @Test
    fun `tolerates carriage returns`() {
        assertEquals(84, BatteryLevel.parseLevel(dump.replace("\n", "\r\n")))
    }

    /**
     * A real dump has three traps: `scale: 100` sits directly after `level:` and also ends in a
     * number, and `Capacity level: 5` *contains* "level:" while meaning something else entirely
     * (it is a 0-5 bucket, not a percentage). Loosening the match to `contains("level:")` reads 5%
     * off a full battery. Reversed so the decoys come first — order must not be what saves us.
     */
    @Test
    fun `does not confuse a neighbouring or similarly-named field for the level`() {
        val reordered = dump.lines().reversed().joinToString("\n")
        assertEquals(84, BatteryLevel.parseLevel(reordered))
    }

    @Test
    fun `fails loudly when there is no level line`() {
        val error = assertThrows<IllegalStateException> {
            BatteryLevel.parseLevel("Current Battery Service state:\n  present: true")
        }
        assertEquals("no 'level:' line in dumpsys battery output", error.message)
    }

    /** An unplugged device can print `level: unknown`; that must fail, not become 0%. */
    @Test
    fun `fails loudly when the level is not a number`() {
        val error = assertThrows<IllegalStateException> {
            BatteryLevel.parseLevel("  level: unknown")
        }
        assertEquals("battery level 'unknown' is not a number", error.message)
    }
}
