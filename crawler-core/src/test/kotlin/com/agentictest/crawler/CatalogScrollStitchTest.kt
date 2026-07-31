package com.agentictest.crawler

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import org.junit.jupiter.api.Test

/**
 * The stitcher against two real consecutive frames of My Demo App's product catalog, pulled
 * off a Pixel with `uiautomator dump`. The synthetic fixtures elsewhere are built to have
 * the shape the code expects; these have the shape a real Android screen actually has —
 * generic `content-desc`s on every row, a scroll container that reports 1611px of height,
 * chrome above and below the list.
 *
 * Both bugs this file pins were found here and only here.
 */
class CatalogScrollStitchTest {

    private val frameWidth = 960
    private val frameHeight = 2142

    private fun fixture(name: String) =
        requireNotNull(javaClass.classLoader.getResourceAsStream(name)) { "missing fixture $name" }
            .readBytes().decodeToString()

    private fun elements(name: String) = ScreenCapture.buildManifest(fixture(name), "catalog").elements

    /** A flat frame in a distinct tint, so the stitch can be read back to its source frame. */
    private fun screenshot(tint: Int): ByteArray {
        val image = BufferedImage(frameWidth, frameHeight, BufferedImage.TYPE_INT_RGB)
        val graphics = image.createGraphics()
        graphics.color = Color(tint, 40, 60)
        graphics.fillRect(0, 0, frameWidth, frameHeight)
        graphics.dispose()
        return ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
    }

    @Test
    fun `the offset comes out of two real frames`() {
        val stitcher = ScrollStitcher(screenshot(10), elements("catalog-frame-1.xml"))

        val offset = stitcher.addFrame(screenshot(120), elements("catalog-frame-2.xml"))

        // Sixteen matched product cells agree on 1346px; the app bar and the scroll container
        // sit at zero, and two stray images disagree at 832. The majority is the scroll.
        assertEquals(1346, offset)
    }

    /**
     * The bug that produced a 95%-black stitched catalog on the device.
     *
     * A scrolling capture ends on a pair of frames that did **not** move — that is how it
     * learns it has hit the bottom. In that pair every element has Δy = 0, so every product
     * row halfway down the screen reads as pinned. Letting it vote pulled the footer up to
     * the middle of the list, collapsed the content band, and left the canvas unpainted.
     */
    @Test
    fun `the final unmoved pair does not turn the product list into chrome`() {
        val first = elements("catalog-frame-1.xml")
        val second = elements("catalog-frame-2.xml")
        val stitcher = ScrollStitcher(screenshot(10), first)
        stitcher.addFrame(screenshot(120), second)
        // The bottom of the list: the same frame again, nothing moved.
        stitcher.addFrame(screenshot(200), second)

        val image = ImageIO.read(ByteArrayInputStream(requireNotNull(stitcher.render())))
        val painted = (0 until image.height).count { y -> (image.getRGB(frameWidth / 2, y) and 0xFFFFFF) != 0 }

        assertEquals(image.height, painted, "every row of the canvas must come from some frame")
    }

    /**
     * And the chrome is found rather than fallen back on: the app bar belongs at the top of
     * the tall image once. Re-drawn every 1346px it reads as a rendering fault and hides the
     * products behind it.
     */
    @Test
    fun `the app bar is drawn once, from the first frame`() {
        val stitcher = ScrollStitcher(screenshot(10), elements("catalog-frame-1.xml"))
        stitcher.addFrame(screenshot(120), elements("catalog-frame-2.xml"))

        val image = ImageIO.read(ByteArrayInputStream(requireNotNull(stitcher.render())))

        // The chrome on this screen is the status bar, the app bar and the "Products"
        // heading — everything above y=398, which is where the pinned elements end.
        assertEquals(10, Color(image.getRGB(frameWidth / 2, 100)).red, "the header is frame one's")

        // The second frame is placed 1346px down, so its own header band would occupy
        // 1346..1744. Those rows have to still be the first frame's content: a repeated app
        // bar is exactly what a second copy of the header there would look like.
        assertEquals(
            10, Color(image.getRGB(frameWidth / 2, 1346 + 100)).red,
            "the second frame's header must not be re-drawn over the first frame's content",
        )
        // And below that, where the second frame's content band starts, it takes over.
        assertEquals(
            120, Color(image.getRGB(frameWidth / 2, 1346 + 500)).red,
            "the second frame's content band must be painted",
        )
    }
}
