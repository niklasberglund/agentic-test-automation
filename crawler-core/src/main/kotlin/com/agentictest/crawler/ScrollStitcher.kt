package com.agentictest.crawler

import com.agentictest.model.SnapshotElement
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.math.abs

/**
 * Turns the frames of a scrolling capture into one tall screenshot, and tells the caller
 * where each frame sits on it so element bounds can be recorded in the same space.
 *
 * Without this a scrolling capture stores the *first* frame's picture, and every element
 * below the fold gets a box drawn against a screen it was never measured in. The elements,
 * names and locators were already right; only the canvas lied.
 *
 * ### How the offset is found
 *
 * Not from the device — UiAutomator2 has no reliable scroll-position API — and not from
 * what the gesture was asked to do, since what actually moves depends on fling, over-scroll
 * and how much content is left. It is measured from the frames themselves: elements present
 * in both frames give one Δy each, and the **largest cluster of agreeing Δy** is the scroll.
 *
 * This is only possible because an identity key survives scrolling ([ElementIdentity]); it
 * is the same matching that additive ingest reconciles on.
 *
 * The same pass separates the screen into two populations, which is the other thing needed:
 *
 * | Δy | what it is |
 * | --- | --- |
 * | ≈ 0 | **pinned chrome** — status bar, app bar, bottom nav |
 * | ≈ −d | the **scrolling content** |
 *
 * Chrome must be found, not assumed, because it is the part that must *not* be repeated
 * down the tall image. A stitched screenshot with the app bar re-drawn every 1500px looks
 * like a bug and hides the content behind it.
 *
 * ### What it refuses
 *
 * [addFrame] returns null when the frames share no positioned element, and the caller stops
 * — the same refusal the ingest guard makes, for the same reason. Rendering also gives up
 * (returns null, keeping the first frame's screenshot) rather than produce something
 * misleading: a capture whose picture is merely incomplete is recoverable, one whose picture
 * is wrong is not.
 */
class ScrollStitcher(firstScreenshotPng: ByteArray, firstElements: List<SnapshotElement>) {

    private val log = org.slf4j.LoggerFactory.getLogger(javaClass)

    private val frames = mutableListOf<ByteArray>()
    private val offsets = mutableListOf(0)
    private var previous = firstElements

    /** How each element has behaved across every pair of frames so far — see [chromeBand]. */
    private val tracks = HashMap<String, Track>()

    private class Track(val top: Int, val bottom: Int) {
        var pinned = 0
        var moved = 0
    }

    /** Decoded once: the pixel reference every offset is refined against. */
    private var previousImage: BufferedImage? =
        runCatching { ImageIO.read(ByteArrayInputStream(firstScreenshotPng)) }.getOrNull()

    /** Known up front so a nonsense offset can be rejected before it reaches the canvas. */
    private val frameHeight: Int? = previousImage?.height

    init {
        frames += firstScreenshotPng
    }

    /**
     * Record a frame and return its offset from the top of the canvas — the value to add to
     * a newly seen element's `y` to put it in the same space as the tall screenshot.
     *
     * Null means the frames have no positioned element in common, so how far this one
     * scrolled is unknowable. Zero means nothing moved.
     */
    fun addFrame(screenshotPng: ByteArray, elements: List<SnapshotElement>): Int? {
        val matches = matchesAgainstPrevious(elements)
        if (matches.isEmpty()) return null

        val estimate = -scrollFrom(matches.map { it.delta })
        // A scroll of a full viewport or more means the frames cannot really overlap, so
        // whatever agreed on that number was not the content moving. Unknowable, not zero:
        // recording zero would stack this frame on top of the last one.
        if (frameHeight != null && estimate >= frameHeight) return null

        val image = runCatching { ImageIO.read(ByteArrayInputStream(screenshotPng)) }.getOrNull()
        val scrolled = measureScroll(image, estimate, matches)
        log.info(
            "frame {}: matched={} hierarchy={}px pixels={}px",
            frames.size, matches.size, estimate, scrolled,
        )

        // A pair of frames that did not scroll says nothing about what is pinned: *nothing*
        // moved, so everything looks fixed to the viewport. The loop's last pair is normally
        // exactly that — a frame that reveals nothing is how it learns it has reached the
        // bottom — and letting it vote turns half the product list into chrome.
        if (scrolled > 0) trackMovement(matches)

        previous = elements
        previousImage = image
        frames += screenshotPng
        offsets += offsets.last() + scrolled.coerceAtLeast(0)
        return offsets.last()
    }

    /**
     * How far the screen scrolled, **measured from the pixels**, with the hierarchy's answer
     * as the fallback.
     *
     * The hierarchy is the weaker of the two and the reason is structural. Its answer is the
     * largest cluster of agreeing element movements, so it is only as good as the number of
     * elements the two frames share — and a scroll of nearly a screenful shares very few. On
     * a real catalog one frame matched 10 elements where its neighbours matched 25, the
     * cluster landed one product row out, and 830px of screen was never recorded: the
     * canvas was short by a row and a row of shirts vanished from it.
     *
     * That failure is invisible to a *narrow* correction — this searched ±72px around the
     * estimate and could not see an error of 830. So the pixels lead: they are the thing
     * being stitched, they are dense where the hierarchy is sparse, and two rows of
     * different products disagree at the pixel level even when their layout is identical.
     *
     * The hierarchy still earns its place. It costs nothing, it needs no overlap in *image*
     * terms, and it is what answers when the pixels cannot: a flat or repetitive region
     * where no shift fits better than any other. [decisive] is the test for that, and when
     * it fails this returns the estimate rather than the winner of a tie.
     */
    private fun measureScroll(image: BufferedImage?, estimate: Int, matches: List<Match>): Int {
        val before = previousImage ?: return estimate
        if (image == null || image.width != before.width || image.height != before.height) return estimate

        // Nothing moved, and the hierarchy is in a far better position to say so than the
        // pixels: it has every matched element agreeing at zero. Searching anyway would find
        // a few pixels of "scroll" in the noise, and a frame that scrolled is a frame whose
        // stationary elements get counted as chrome.
        if (estimate <= 0) return estimate

        // Compare over the part of the screen that scrolls. Chrome agrees with itself at
        // every candidate shift, and including it only flattens the signal.
        val band = if (tracks.isEmpty()) null else chromeBand(image.height)
        var top = (band?.first ?: 0).coerceIn(0, image.height)
        var bottom = (band?.second ?: image.height).coerceIn(top, image.height)

        // The search has to be able to reach the hierarchy's answer, or the two are not being
        // compared — they are being asked different questions, and whatever the truncated
        // search turns up wins by default. This is how the first pair went wrong: with no
        // container known yet its region was the matched elements alone, the range stopped
        // at 688px, and a 958px scroll was answered with 126.
        if (bottom - top - MIN_PIXEL_OVERLAP_PX < estimate + COARSE_STRIDE_PX) {
            top = 0
            bottom = image.height
        }
        val furthest = bottom - top - MIN_PIXEL_OVERLAP_PX
        if (furthest < estimate + COARSE_STRIDE_PX) return estimate

        // Coarse pass over every plausible scroll, then fine around the winner. A stride of
        // a few pixels cannot step over the true minimum's basin, and it turns thousands of
        // candidates into hundreds.
        val scores = mutableListOf<Long>()
        var coarse = -1
        var coarseScore = Long.MAX_VALUE
        var candidate = COARSE_STRIDE_PX
        while (candidate <= furthest) {
            disagreement(before, image, candidate, top, bottom)?.let { mean ->
                scores += mean
                if (mean < coarseScore) { coarseScore = mean; coarse = candidate }
            }
            candidate += COARSE_STRIDE_PX
        }
        if (coarse < 0 || scores.size < MIN_PIXEL_CANDIDATES) return estimate

        var best = coarse
        var bestScore = coarseScore
        for (fine in (coarse - COARSE_STRIDE_PX)..(coarse + COARSE_STRIDE_PX)) {
            if (fine < MIN_SCROLL_PX) continue
            val mean = disagreement(before, image, fine, top, bottom) ?: continue
            if (mean < bestScore) { bestScore = mean; best = fine }
        }

        // Decisive means "this shift fits, and the others do not". Against a typical
        // candidate the true one is orders of magnitude better; on a blank region nothing
        // stands out and the pixels have no opinion worth having.
        val typical = scores.sorted()[scores.size / 2]
        val decisive = bestScore * PIXEL_ACCEPT_RATIO < typical
        return if (decisive) best else estimate
    }

    /** Mean squared colour difference between the frames at [candidate], or null if too thin. */
    private fun disagreement(
        before: BufferedImage,
        image: BufferedImage,
        candidate: Int,
        top: Int,
        bottom: Int,
    ): Long? {
        var score = 0L
        var samples = 0
        var y = top + candidate
        while (y < bottom) {
            var x = 8
            while (x < image.width) {
                val a = before.getRGB(x, y)
                val b = image.getRGB(x, y - candidate)
                val dr = (a shr 16 and 255) - (b shr 16 and 255)
                val dg = (a shr 8 and 255) - (b shr 8 and 255)
                val db = (a and 255) - (b and 255)
                score += (dr * dr + dg * dg + db * db).toLong()
                samples++
                x += 16
            }
            y += 8
        }
        return if (samples > MIN_REFINE_SAMPLES) score / samples else null
    }

    /**
     * [top] and [bottom] are where the element was **before** this scroll, not after. For
     * pinned chrome the two are the same; for a row they are not, and the earlier position
     * is the one still inside the scroll container — a row on its way out has the later one
     * clipped to the container's edge or off the screen entirely, which is no evidence of
     * where the content lives.
     */
    private class Match(val key: String, val delta: Int, val top: Int, val bottom: Int)

    private fun matchesAgainstPrevious(elements: List<SnapshotElement>): List<Match> {
        val before = previous
            .filter { it.identityKey.isNotBlank() && it.boundingBox != null }
            .associate { it.identityKey to it.boundingBox!! }
        return elements.mapNotNull { element ->
            val box = element.boundingBox ?: return@mapNotNull null
            val key = element.identityKey.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val was = before[key] ?: return@mapNotNull null
            Match(key = key, delta = box.y - was.y, top = was.y, bottom = was.y + was.height)
        }
    }

    /**
     * The scroll is the largest cluster **among the elements that moved**.
     *
     * Excluding the stationary ones first is the part that matters. An average would be
     * dragged toward zero by the pinned chrome, and simply taking the biggest cluster of
     * everything reads a screen with a tall toolbar and a short list as not having scrolled
     * at all — eight pinned nodes outvote one moving one, and the frame gets stacked on top
     * of its predecessor. Chrome sits at zero by definition and is never the scroll; if
     * *nothing* moved, there is no cluster to find and the answer is genuinely zero.
     */
    private fun scrollFrom(deltas: List<Int>): Int {
        val moved = deltas.filter { abs(it) >= MIN_SCROLL_PX }
        val best = moved.maxByOrNull { candidate -> moved.count { abs(it - candidate) <= TOLERANCE_PX } }
            ?: return 0
        val members = moved.filter { abs(it - best) <= TOLERANCE_PX }.sorted()
        return members[members.size / 2]
    }

    /** Whether each matched element held still or moved, this pair of frames. */
    private fun trackMovement(matches: List<Match>) {
        matches.forEach { match ->
            val track = tracks.getOrPut(match.key) { Track(match.top, match.bottom) }
            if (abs(match.delta) <= TOLERANCE_PX) track.pinned++ else track.moved++
        }
    }

    /**
     * The band of the viewport that scrolls. Only this is taken from every frame; everything
     * outside it is chrome, drawn once from the frame it belongs to.
     *
     * **It is the scroll container's own bounds** — found as the smallest element that never
     * moved and vertically contains everything that did. That is what a scroll container is,
     * and nothing else gives the right answer. Taking the band from "below the lowest pinned
     * element near the top" instead put its edge at the bottom of the *heading* (y=398 on a
     * real catalog) when the list actually begins at the container's top (y=477). The 79px
     * between them are pinned blank space, unrelated to the scroll — so pasting a later
     * frame's copy of them at that frame's offset painted blank over real content and tore a
     * gap through every seam, cutting the product images in half.
     *
     * The rule this rests on: a row of pixels may be copied from frame *i* only if it is
     * related to frame *i−1* by the measured scroll. Inside the container that holds; one
     * pixel outside it does not.
     *
     * **Chrome is what never moved, not what once didn't.** An earlier version accumulated
     * the highest header and lowest footer seen across all frames, so a single element that
     * happened to sit still for one pair permanently collapsed the band — on a real catalog
     * it shrank the content strip to 45px and the image came out 95% black.
     *
     * The [MIN_CONTENT_FRACTION] floor is the last line of defence. If the band ever comes
     * out implausibly thin, this abandons the analysis and treats the whole viewport as
     * content. Repeating a toolbar down the image is a cosmetic flaw; losing the image is
     * not, and the two failures should not be one decision away.
     */
    private fun chromeBand(frameHeight: Int): Pair<Int, Int> {
        val moved = tracks.values.filter { it.moved > 0 }
        val pinned = tracks.values.filter { it.moved == 0 && it.pinned > 0 }
        if (moved.isEmpty()) return 0 to frameHeight

        val scrolledTop = moved.minOf { it.top }
        val scrolledBottom = moved.maxOf { it.bottom }
        val container = pinned
            .filter { it.top <= scrolledTop && it.bottom >= scrolledBottom }
            .minByOrNull { it.bottom - it.top }

        // With no container to be found, the scrolled elements' own extent is the best
        // available answer — it is at least guaranteed to be content.
        val header = (container?.top ?: scrolledTop).coerceIn(0, frameHeight)
        val footer = (container?.bottom ?: scrolledBottom).coerceIn(header, frameHeight)
        return if (footer - header < frameHeight * MIN_CONTENT_FRACTION) 0 to frameHeight else header to footer
    }

    /**
     * The tall screenshot: the first frame's header, then every frame's content band at its
     * offset, then the last frame's footer. Null when there is nothing to stitch (a
     * single-frame capture) or the frames cannot be decoded — the caller keeps frame one.
     *
     * Overlapping bands are simply overwritten by the later frame. They show the same
     * content, so the seam is invisible, and painting only the newly-revealed strip would
     * mean trusting the measured offset to the pixel.
     */
    fun render(): ByteArray? {
        if (frames.size < 2) return null
        return runCatching {
            val images = frames.map { ImageIO.read(ByteArrayInputStream(it)) ?: error("undecodable frame") }
            val width = images.first().width
            val frameHeight = images.first().height
            require(images.all { it.width == width && it.height == frameHeight }) { "frames differ in size" }

            val (top, bottom) = chromeBand(frameHeight)
            val header = top.coerceIn(0, frameHeight)
            val footer = bottom.coerceIn(header, frameHeight)
            log.info("stitching {} frames: band=[{},{}) of {}px, canvas={}px", frames.size, header, footer, frameHeight, offsets.last() + frameHeight)
            val canvasHeight = offsets.last() + frameHeight
            require(canvasHeight <= MAX_CANVAS_PX) { "stitched canvas would be ${canvasHeight}px tall" }

            val canvas = BufferedImage(width, canvasHeight, BufferedImage.TYPE_INT_RGB)
            val graphics = canvas.createGraphics()
            try {
                images.forEachIndexed { index, image ->
                    val band = image.getSubimage(0, header, width, footer - header)
                    graphics.drawImage(band, 0, offsets[index] + header, null)
                }
                // The chrome, once each, from the frame where it belongs: the header from the
                // top of the screen and the footer from the bottom. Both are skipped when
                // absent — a zero-height subimage is an error, not an empty draw.
                if (header > 0) {
                    graphics.drawImage(images.first().getSubimage(0, 0, width, header), 0, 0, null)
                }
                if (footer < frameHeight) {
                    val tail = images.last().getSubimage(0, footer, width, frameHeight - footer)
                    graphics.drawImage(tail, 0, offsets.last() + footer, null)
                }
            } finally {
                graphics.dispose()
            }

            ByteArrayOutputStream().also { ImageIO.write(canvas, "png", it) }.toByteArray()
        }.getOrNull()
    }

    private companion object {
        /** Δy within this of each other are the same movement — rounding and sub-pixel layout. */
        const val TOLERANCE_PX = 8

        /** Below this the screen did not scroll; it settled. */
        const val MIN_SCROLL_PX = 16

        /** A guard on memory, not on taste: 30k px of canvas is already an unreadable image. */
        const val MAX_CANVAS_PX = 30_000

        /** Below this share of the viewport, the detected content band is not believable. */
        const val MIN_CONTENT_FRACTION = 0.5

        /** Too little overlap left to judge a candidate shift by. */
        const val MIN_REFINE_SAMPLES = 400

        /** Pixels the frames must still share for a candidate scroll to be measurable. */
        const val MIN_PIXEL_OVERLAP_PX = 200

        /** Narrow enough not to step over the true minimum, wide enough to stay cheap. */
        const val COARSE_STRIDE_PX = 4

        /** Fewer candidates than this and there is no distribution to judge a winner against. */
        const val MIN_PIXEL_CANDIDATES = 8

        /** The winning shift must be this many times better than a typical one to be believed. */
        const val PIXEL_ACCEPT_RATIO = 4L
    }
}
