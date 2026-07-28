package com.agentictest.backend

import com.agentictest.backend.device.DeviceDriver
import com.agentictest.backend.device.DeviceDriverFactory
import com.agentictest.backend.device.DeviceSessionService
import com.agentictest.backend.repo.NotFoundException
import com.agentictest.model.CreateDeviceSessionRequest
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** Two screens with different structure, so fingerprints differ and dedup is observable. */
private const val LOGIN_XML = """
<hierarchy>
  <node class="android.widget.EditText" resource-id="com.demo:id/user" bounds="[0,0][100,50]" />
  <node class="android.widget.Button" resource-id="com.demo:id/login" text="Sign in" bounds="[0,60][100,110]" clickable="true" />
</hierarchy>
"""

private const val HOME_XML = """
<hierarchy>
  <node class="android.widget.TextView" resource-id="com.demo:id/greeting" text="Welcome" bounds="[0,0][200,40]" />
</hierarchy>
"""

private class FakeDeviceDriver(var xml: String) : DeviceDriver {
    override val platformName = "Android"
    override val deviceName = "fake-emulator"
    var quitCount = 0
        private set

    override fun pageSource() = xml
    override fun screenshotPng() = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
    override fun quit() {
        quitCount++
    }
}

class DeviceSessionServiceTest {

    private class Rig(idleTimeoutMillis: Long = DeviceSessionService.DEFAULT_IDLE_TIMEOUT_MILLIS) {
        val base = TestRig()
        val app = base.repo.createApp("demo", "android")
        val version = base.repo.createVersion(app.id, "1.0")
        val driver = FakeDeviceDriver(LOGIN_XML)
        var now = 1_000L
        val opened = mutableListOf<CreateDeviceSessionRequest>()

        val service = DeviceSessionService(
            repo = base.repo,
            blobStore = base.blobStore,
            driverFactory = DeviceDriverFactory { request ->
                opened += request
                driver
            },
            idleTimeoutMillis = idleTimeoutMillis,
            clock = { now },
        )

        fun request() = CreateDeviceSessionRequest(appVersionId = version.id)
    }

    @Test
    fun `capture ingests the live screen and dedups on repeat`() = runBlocking {
        val rig = Rig()
        val session = rig.service.start(rig.request())

        val first = rig.service.capture(session.id, "Login Screen")
        val again = rig.service.capture(session.id, "Login Screen")

        assertTrue(first.created)
        assertFalse(again.created, "capturing the same screen twice must dedup by fingerprint")
        assertEquals(first.viewId, again.viewId)

        // A different screen is a different view.
        rig.driver.xml = HOME_XML
        val home = rig.service.capture(session.id, "Home")
        assertTrue(home.created)

        val views = rig.base.repo.listViews(rig.version.id)
        assertEquals(2, views.size)
        assertEquals(setOf("login_screen", "home"), views.map { it.slug }.toSet())
        assertTrue(views.all { it.screenshotBlob != null && it.pageSourceBlob != null })
        assertEquals(3, rig.service.get(session.id).captureCount)
    }

    @Test
    fun `capture attaches elements found in the page source`() = runBlocking {
        val rig = Rig()
        val session = rig.service.start(rig.request())

        val result = rig.service.capture(session.id, "login")

        val elements = rig.base.repo.listElements(result.viewId)
        assertEquals(2, elements.size, "the EditText and the Button are both interesting")
        assertTrue(elements.all { it.locators.isNotEmpty() })
    }

    @Test
    fun `starting against an unknown app version never opens a driver`() = runBlocking {
        val rig = Rig()

        assertThrows<Exception> {
            runBlocking { rig.service.start(rig.request().copy(appVersionId = "missing")) }
        }
        assertTrue(rig.opened.isEmpty(), "must validate the version before touching Appium")
    }

    @Test
    fun `ending a session quits the driver and makes it unusable`() = runBlocking {
        val rig = Rig()
        val session = rig.service.start(rig.request())

        rig.service.end(session.id)

        assertEquals(1, rig.driver.quitCount)
        assertTrue(rig.service.list().isEmpty())
        assertThrows<NotFoundException> {
            runBlocking { rig.service.capture(session.id, "login") }
        }
    }

    @Test
    fun `idle sessions are reaped`() = runBlocking {
        val rig = Rig(idleTimeoutMillis = 5_000)
        val session = rig.service.start(rig.request())

        rig.now += 4_000
        rig.service.reapIdle()
        assertEquals(1, rig.service.list().size, "still within the idle window")

        rig.now += 2_000
        rig.service.reapIdle()
        assertTrue(rig.service.list().isEmpty())
        assertEquals(1, rig.driver.quitCount)
        assertEquals(session.appVersionId, rig.version.id)
    }

    @Test
    fun `a capture keeps the session alive`() = runBlocking {
        val rig = Rig(idleTimeoutMillis = 5_000)
        val session = rig.service.start(rig.request())

        rig.now += 4_000
        rig.service.capture(session.id, "login")
        rig.now += 4_000
        rig.service.reapIdle()

        assertEquals(1, rig.service.list().size, "capture must refresh lastUsedAt")
        assertEquals(session.id, rig.service.list().single().id)
    }
}
