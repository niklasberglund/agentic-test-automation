package com.agentictest.backend

import com.agentictest.backend.device.DeviceDriver
import com.agentictest.backend.device.DeviceDriverFactory
import com.agentictest.backend.device.DeviceSessionService
import com.agentictest.backend.repo.NotFoundException
import com.agentictest.model.CreateDeviceSessionRequest
import com.agentictest.model.ScrollCaptureStop
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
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

/**
 * A scrollable list showing [rows]. Consecutive frames of a scrolling capture overlap by
 * construction here, exactly as they must on a real device — the identity keys the rows
 * share are what tells the loop it is still on the same screen.
 */
private fun listFrame(vararg rows: Int): String = buildString {
    append("""<hierarchy><node class="androidx.recyclerview.widget.RecyclerView" """)
    append("""resource-id="com.demo:id/list" scrollable="true" bounds="[0,0][400,800]">""")
    rows.forEachIndexed { index, row ->
        append("""<node class="android.widget.TextView" resource-id="com.demo:id/row_$row" """)
        append("""text="Item $row" bounds="[0,${index * 100}][400,${index * 100 + 100}]" clickable="true" />""")
    }
    append("</node></hierarchy>")
}

/**
 * [frames], when set, is what the device shows after each successive scroll — the fixture
 * for a screen taller than the screen. Past the end it keeps returning the last one, which
 * is what a real device at the bottom of a list does.
 */
private class FakeDeviceDriver(var xml: String) : DeviceDriver {
    override val platformName = "Android"
    override val deviceName = "fake-emulator"
    var quitCount = 0
        private set
    var scrollCount = 0
        private set
    var frames: List<String>? = null

    override fun pageSource() = frames?.getOrNull(scrollCount) ?: frames?.last() ?: xml

    /**
     * A real PNG matching the bounds in [listFrame], tinted by scroll position, so a
     * stitched capture can be decoded and read back. The device's screenshot and its
     * hierarchy have to agree on dimensions or nothing downstream lines up.
     */
    override fun screenshotPng(): ByteArray {
        val image = BufferedImage(400, 800, BufferedImage.TYPE_INT_RGB)
        val graphics = image.createGraphics()
        graphics.color = Color(10 + scrollCount * 20, 40, 60)
        graphics.fillRect(0, 0, 400, 800)
        graphics.dispose()
        return ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
    }

    override fun scrollDown(percent: Double) {
        scrollCount++
    }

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

    /** The point of the button: one view holding more of the screen than fits on it. */
    @Test
    fun `a scrolling capture unions its frames into one view`() = runBlocking {
        val rig = Rig()
        val session = rig.service.start(rig.request())
        rig.driver.frames = listOf(
            listFrame(1, 2, 3, 4),
            listFrame(3, 4, 5, 6),
            listFrame(5, 6, 7, 8),
            listFrame(5, 6, 7, 8), // the bottom: the swipe reveals nothing further
        )

        val result = rig.service.captureScrolling(session.id, "product list", maxFrames = 12)

        assertEquals(1, rig.base.repo.listViews(rig.version.id).size, "one screen, one view")
        assertEquals(ScrollCaptureStop.EXHAUSTED, result.stoppedBecause)
        assertEquals(4, result.framesCaptured)
        // eight rows plus the scrollable container itself
        assertEquals(9, rig.base.repo.listElements(result.viewId).size)
        assertEquals(9, result.elementsAdded)
    }

    /**
     * The picture has to cover the whole screen too, or every element below the fold gets a
     * box drawn against a screenshot it was never measured in. The stitched image is as tall
     * as the scroll went, and element bounds are recorded in that same space.
     */
    @Test
    fun `a scrolling capture stores one tall screenshot and bounds to match`() = runBlocking {
        val rig = Rig()
        val session = rig.service.start(rig.request())
        rig.driver.frames = listOf(
            listFrame(1, 2, 3, 4),
            listFrame(3, 4, 5, 6),
            listFrame(5, 6, 7, 8),
            listFrame(5, 6, 7, 8),
        )

        val result = rig.service.captureScrolling(session.id, "product list", maxFrames = 12)

        // Each frame scrolled two rows — 200px — so the third sits 400px down a canvas one
        // frame taller than that.
        val blob = requireNotNull(rig.base.repo.getView(result.viewId).screenshotBlob)
        val stitched = ImageIO.read(ByteArrayInputStream(requireNotNull(rig.base.blobStore.get(blob))))
        assertEquals(400, stitched.width, "stitching is vertical only")
        assertEquals(1200, stitched.height, "400px of scroll plus one 800px frame")

        // Rows only ever occupy the top 400px of a frame, so a box below that can only have
        // come from a later frame being placed further down the canvas.
        val lowest = rig.base.repo.listElements(result.viewId).mapNotNull { it.boundingBox?.y }.max()
        assertEquals(700, lowest, "the last row seen, three scrolls down")
    }

    /**
     * The guard that makes this safe to automate: a swipe that navigates instead of
     * scrolling must not fuse two screens into one view. The offending frame is dropped
     * whole — it is not ingested as its own view either, because the operator asked for one
     * screen and a half-captured second one is not something they can act on.
     */
    @Test
    fun `a scrolling capture stops when a swipe leaves the screen`() = runBlocking {
        val rig = Rig()
        val session = rig.service.start(rig.request())
        rig.driver.frames = listOf(listFrame(1, 2, 3, 4), HOME_XML)

        val result = rig.service.captureScrolling(session.id, "product list", maxFrames = 12)

        assertEquals(ScrollCaptureStop.LEFT_THE_SCREEN, result.stoppedBecause)
        assertEquals(1, result.framesCaptured)
        assertEquals(1, rig.base.repo.listViews(rig.version.id).size)
        assertEquals(5, rig.base.repo.listElements(result.viewId).size, "only the first frame's elements")
    }

    /**
     * An infinite feed has no bottom, so the loop needs one. Hitting it is reported, not
     * dressed up as success — the view is a prefix of the screen and the operator has to
     * know that.
     */
    @Test
    fun `hitting the frame limit is reported rather than passed off as the whole screen`() = runBlocking {
        val rig = Rig()
        val session = rig.service.start(rig.request())
        rig.driver.frames = (1..20).map { listFrame(it, it + 1, it + 2) }

        val result = rig.service.captureScrolling(session.id, "feed", maxFrames = 3)

        assertEquals(ScrollCaptureStop.FRAME_LIMIT, result.stoppedBecause)
        assertEquals(3, result.framesCaptured)
        assertEquals(2, rig.driver.scrollCount, "one scroll between each pair of frames, and no trailing one")
    }

    /** Pressing it on a screen already captured adds to that view rather than forking it. */
    @Test
    fun `a scrolling capture of a known screen extends the view it already has`() = runBlocking {
        val rig = Rig()
        val session = rig.service.start(rig.request())
        rig.driver.xml = listFrame(1, 2, 3, 4)
        val plain = rig.service.capture(session.id, "product list")

        rig.driver.frames = listOf(listFrame(1, 2, 3, 4), listFrame(3, 4, 5, 6), listFrame(3, 4, 5, 6))
        val result = rig.service.captureScrolling(session.id, "product list", maxFrames = 12)

        assertFalse(result.created)
        assertEquals(plain.viewId, result.viewId)
        assertEquals(1, rig.base.repo.listViews(rig.version.id).size)
        assertEquals(7, rig.base.repo.listElements(result.viewId).size)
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
