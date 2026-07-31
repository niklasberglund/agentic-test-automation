package com.agentictest.crawler

import com.agentictest.model.BoundingBox
import com.agentictest.model.ElementKind
import com.agentictest.model.SnapshotElement
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import org.junit.jupiter.api.Test

class ScrollStitcherTest {

    private val width = 100
    private val height = 400

    /** A frame whose every row is a distinct shade, so a stitch can be read back row by row. */
    private fun frame(tint: Int): ByteArray {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until height) {
            val colour = Color(tint, (y * 255 / height), 0).rgb
            for (x in 0 until width) image.setRGB(x, y, colour)
        }
        return ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
    }

    private fun element(key: String, y: Int, height: Int = 20) = SnapshotElement(
        description = key,
        kind = ElementKind.TEXT,
        boundingBox = BoundingBox(0, y, width, height),
        locators = emptyList(),
        identityKey = key,
    )

    /** Chrome pinned at the top, then rows that move by [scrolledBy]. */
    private fun screen(scrolledBy: Int, rows: IntRange) =
        listOf(element("appbar", 0, 60)) + rows.map { element("row$it", it * 100 - scrolledBy) }

    @Test
    fun `the offset is measured from what two frames have in common`() {
        val stitcher = ScrollStitcher(frame(10), screen(0, 1..4))

        val offset = stitcher.addFrame(frame(20), screen(240, 1..6))

        assertEquals(240, offset, "every row moved up 240px, so the viewport moved down 240px")
    }

    /** Offsets accumulate: frame three is however far the first two scrolls went. */
    @Test
    fun `offsets accumulate across frames`() {
        val stitcher = ScrollStitcher(frame(10), screen(0, 1..4))

        stitcher.addFrame(frame(20), screen(240, 1..6))
        val second = stitcher.addFrame(frame(30), screen(480, 3..8))

        assertEquals(480, second)
    }

    /**
     * The chrome sits at Δy = 0 and would drag an average toward zero; on a short list it
     * can outvote the content outright, which is why this takes the largest agreeing cluster
     * rather than a mean or a median of everything.
     */
    @Test
    fun `pinned chrome does not pull the offset toward zero`() {
        val pinned = (1..8).map { element("chrome$it", it * 10, 8) }
        val stitcher = ScrollStitcher(frame(10), pinned + listOf(element("row", 300)))

        val offset = stitcher.addFrame(frame(20), pinned + listOf(element("row", 100)))

        assertEquals(200, offset, "one moving element against eight pinned ones is still the scroll")
    }

    /** Sub-pixel layout and rounding move rows by a pixel or two; that is not a disagreement. */
    @Test
    fun `near-identical deltas are one movement`() {
        val stitcher = ScrollStitcher(frame(10), screen(0, 1..4))

        // Rows started at 100/200/300 and moved by 237, 238 and 240 — one movement, reported
        // by three elements that each rounded slightly differently.
        val offset = stitcher.addFrame(
            frame(20),
            listOf(element("appbar", 0, 60)) +
                listOf(element("row1", -137), element("row2", -38), element("row3", 60)),
        )

        assertTrue(offset in 237..240, "expected roughly 238, got $offset")
    }

    /**
     * The hierarchy and the screenshot are two separate reads of the device, a moment apart.
     * A list still settling in that moment moves between them, so the scroll that is true of
     * the hierarchy is a few pixels wrong for the picture — and a band placed at that offset
     * drops a thin strip of the screen. On a real catalog it sliced the bottom off a price
     * and pulled the rating stars up against it.
     *
     * Here the elements claim 200 and the pixels say 240. The pixels win.
     */
    @Test
    fun `the offset is corrected against the pixels when the hierarchy disagrees`() {
        val tall = 1200
        val wide = 200
        // Textured so one shift genuinely fits better than its neighbours.
        fun textured(shift: Int): ByteArray {
            val image = BufferedImage(wide, tall, BufferedImage.TYPE_INT_RGB)
            for (y in 0 until tall) {
                val v = (y + shift) * 7
                val colour = Color(v % 251, (v / 3) % 241, (v / 7) % 233).rgb
                for (x in 0 until wide) image.setRGB(x, y, colour)
            }
            return ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
        }

        fun rows(shift: Int) = listOf(element("appbar", 0, 60), element("list", 80, 1000)) +
            listOf(100, 300, 500, 700).mapIndexed { i, y -> element("row$i", y - shift, 100) }

        val stitcher = ScrollStitcher(textured(0), rows(0))
        // The picture moved 240px; the hierarchy was read when it had only moved 200.
        val offset = stitcher.addFrame(textured(240), rows(200))

        assertEquals(240, offset)
    }

    /**
     * And the correction has to earn its place: over a flat or repetitive region every
     * candidate shift scores alike, and crowning the winner of a tie would move the band for
     * no reason — or, down a list of near-identical rows, move it a whole row.
     */
    @Test
    fun `a tie leaves the measured offset alone`() {
        val stitcher = ScrollStitcher(frame(10), screen(0, 1..4))

        // `frame` paints a smooth vertical gradient: no shift fits better than any other.
        val offset = stitcher.addFrame(frame(10), screen(240, 1..6))

        assertEquals(240, offset)
    }

    /** A settle is not a scroll — the loop must not record a bogus offset for one. */
    @Test
    fun `a frame that did not move has no offset`() {
        val stitcher = ScrollStitcher(frame(10), screen(0, 1..4))

        assertEquals(0, stitcher.addFrame(frame(20), screen(2, 1..4)))
    }

    /**
     * The same refusal ingest makes: no element in common means this is not the same screen
     * scrolled, and how far it moved is unknowable rather than zero.
     */
    @Test
    fun `a frame sharing nothing has no measurable offset`() {
        val stitcher = ScrollStitcher(frame(10), screen(0, 1..4))

        assertNull(stitcher.addFrame(frame(20), listOf(element("somewhere_else", 100))))
    }

    @Test
    fun `a single frame is not stitched`() {
        assertNull(ScrollStitcher(frame(10), screen(0, 1..4)).render(), "there is nothing to stitch")
    }

    @Test
    fun `the stitched image is as tall as the scroll went`() {
        val stitcher = ScrollStitcher(frame(10), screen(0, 1..4))
        stitcher.addFrame(frame(20), screen(240, 1..6))
        stitcher.addFrame(frame(30), screen(480, 3..8))

        val png = requireNotNull(stitcher.render()) { "the frames must stitch" }
        val image = ImageIO.read(ByteArrayInputStream(png))

        assertEquals(width, image.width, "stitching is vertical only")
        assertEquals(480 + height, image.height, "last frame's offset plus one full frame")
    }

    /**
     * The failure this cost a real capture: an element that held still for *one* pair of
     * frames — a row landing where its neighbour had been — was read as chrome, and the
     * content band collapsed around it. The stitched catalog came out 95% black, with 45px
     * slivers of content every 960px.
     *
     * Chrome is what never moved, not what once didn't.
     */
    @Test
    fun `an element that holds still once is not chrome`() {
        val stitcher = ScrollStitcher(frame(10), screen(0, 1..4))

        // Second frame: the rows scroll, and one of them happens to land exactly where the
        // row above it was — its Δy against *itself* is a full row, but a naive reading of
        // "something here didn't move" would take the row's position as fixed.
        stitcher.addFrame(frame(20), screen(100, 1..5) + listOf(element("blip", 300)))
        stitcher.addFrame(frame(30), screen(200, 1..6) + listOf(element("blip", 40)))

        val image = ImageIO.read(ByteArrayInputStream(requireNotNull(stitcher.render())))
        val opaque = (0 until image.height).count { y -> (image.getRGB(0, y) and 0xFFFFFF) != 0 }

        assertTrue(opaque > image.height * 0.9, "only $opaque of ${image.height} rows were painted")
    }

    /**
     * The floor under all of it. However the band is measured, an implausibly thin one means
     * the measurement is wrong, and the answer is to stitch the whole viewport: a repeated
     * toolbar is cosmetic, a black image is not.
     */
    @Test
    fun `an implausible content band is abandoned rather than obeyed`() {
        // Everything on this screen except one row is pinned, so a header taken at face
        // value would swallow almost the entire viewport.
        val pinned = (1..20).map { element("chrome$it", it * 19, 8) }
        val stitcher = ScrollStitcher(frame(10), pinned + listOf(element("row", 390)))
        stitcher.addFrame(frame(90), pinned + listOf(element("row", 190)))

        val image = ImageIO.read(ByteArrayInputStream(requireNotNull(stitcher.render())))
        val opaque = (0 until image.height).count { y -> (image.getRGB(0, y) and 0xFFFFFF) != 0 }

        assertTrue(opaque > image.height * 0.9, "only $opaque of ${image.height} rows were painted")
    }

    /**
     * The gap that tore through every seam on a real catalog.
     *
     * Between the pinned heading and the top of the list there is a strip of pinned blank
     * space — 79px of it on the device. It is not part of the scroll, so a later frame's
     * copy of it is not related to the frame before by the measured offset. Taking the band
     * from "the lowest pinned element near the top" swept that strip into every frame's
     * band, and pasting it at the frame's offset painted blank space over real content: the
     * product images came out sliced in half.
     *
     * The band has to be the scroll container's own bounds.
     */
    @Test
    fun `the band is the scroll container, not the pinned element above it`() {
        // 0..60 app bar, 70..90 heading, 90..100 a pinned gap, 100..380 the list.
        fun screenAt(vararg rowTops: Int) = listOf(
            element("appbar", 0, 60),
            element("heading", 70, 20),
            element("list", 100, 280),
        ) + rowTops.mapIndexed { index, top -> element("row${index + rowTops.size}", top, 60) }

        val stitcher = ScrollStitcher(frame(10), screenAt(110, 180, 250, 320))
        // Scrolled by 140: the third and fourth rows are now first and second.
        stitcher.addFrame(frame(200), screenAt(-30, 40, 110, 180))

        val image = ImageIO.read(ByteArrayInputStream(requireNotNull(stitcher.render())))

        assertEquals(
            10, Color(image.getRGB(0, 140 + 95)).red,
            "the pinned gap above the list must never be copied out of a later frame",
        )
        assertEquals(
            200, Color(image.getRGB(0, 140 + 105)).red,
            "and the list's own content must be, starting exactly at the container's top",
        )
    }

    /**
     * The point of finding the chrome: a header re-drawn every 240px down the tall image
     * looks like a rendering bug and hides the content behind it. It belongs at the top,
     * once, from the frame that owns it.
     */
    @Test
    fun `pinned chrome appears once, at the top`() {
        // The app bar is the top 60px and never moves; rows below it scroll.
        val stitcher = ScrollStitcher(frame(10), screen(0, 1..4))
        stitcher.addFrame(frame(200), screen(240, 1..6))

        val png = requireNotNull(stitcher.render()) { "the frames must stitch" }
        val image = ImageIO.read(ByteArrayInputStream(png))

        // Frame one tinted red=10, frame two red=200. Below the header, at the second
        // frame's offset, the pixels have to come from the second frame.
        assertEquals(10, Color(image.getRGB(0, 10)).red, "the header is the first frame's")
        assertEquals(200, Color(image.getRGB(0, 240 + 100)).red, "content there is the second frame's")
    }
}
