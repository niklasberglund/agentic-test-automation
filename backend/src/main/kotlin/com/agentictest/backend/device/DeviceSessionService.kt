package com.agentictest.backend.device

import com.agentictest.backend.naming.SnapshotIngestor
import com.agentictest.backend.repo.BlobStore
import com.agentictest.backend.repo.NotFoundException
import com.agentictest.backend.repo.RepositoryService
import com.agentictest.crawler.ScreenCapture
import com.agentictest.crawler.ScrollStitcher
import com.agentictest.crawler.slugify
import com.agentictest.model.SnapshotManifest
import com.agentictest.model.CreateDeviceSessionRequest
import com.agentictest.model.DeviceSessionDto
import com.agentictest.model.ScrollCaptureResult
import com.agentictest.model.ScrollCaptureStop
import com.agentictest.model.SnapshotResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Live Appium sessions owned by the backend, so the operator can drive the app by hand
 * and press "capture" in the browser.
 *
 * These are deliberately in-memory and process-scoped: a session is a live socket to a
 * device, so it cannot outlive the process that opened it and there is nothing worth
 * persisting. A restart drops them, which is the honest outcome.
 *
 * A WebDriver instance is not thread-safe, so every driver call for a given session goes
 * through that session's [Mutex] — two capture clicks in flight at once would otherwise
 * interleave on the same HTTP connection.
 */
class DeviceSessionService(
    private val repo: RepositoryService,
    private val blobStore: BlobStore,
    private val ingestor: SnapshotIngestor = SnapshotIngestor(repo),
    private val driverFactory: DeviceDriverFactory = AppiumDeviceDriverFactory(),
    private val idleTimeoutMillis: Long = DEFAULT_IDLE_TIMEOUT_MILLIS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val sessions = ConcurrentHashMap<String, Entry>()

    private class Entry(
        val id: String,
        val appVersionId: String,
        val appiumUrl: String,
        val driver: DeviceDriver,
        val createdAt: Long,
    ) {
        val lock = Mutex()
        val captureCount = AtomicInteger(0)

        @Volatile
        var lastUsedAt: Long = createdAt

        fun toDto() = DeviceSessionDto(
            id = id,
            appVersionId = appVersionId,
            appiumUrl = appiumUrl,
            platformName = driver.platformName,
            deviceName = driver.deviceName,
            createdAt = createdAt,
            lastUsedAt = lastUsedAt,
            captureCount = captureCount.get(),
        )
    }

    suspend fun start(request: CreateDeviceSessionRequest): DeviceSessionDto {
        // Fail before touching Appium if the target version is bogus — otherwise we would
        // open a real device session that can never ingest anything.
        repo.getVersion(request.appVersionId)
        reapIdle()

        val driver = withContext(Dispatchers.IO) { driverFactory.open(request) }
        val now = clock()
        val entry = Entry(
            id = "devsess_" + UUID.randomUUID().toString().replace("-", "").take(24),
            appVersionId = request.appVersionId,
            appiumUrl = request.appiumUrl,
            driver = driver,
            createdAt = now,
        )
        sessions[entry.id] = entry
        log.info("opened device session {} against {}", entry.id, request.appiumUrl)
        return entry.toDto()
    }

    fun list(): List<DeviceSessionDto> = sessions.values.sortedBy { it.createdAt }.map { it.toDto() }

    fun get(id: String): DeviceSessionDto = entry(id).toDto()

    /**
     * Grab whatever is on screen right now and push it through the same ingest path the
     * crawler uses, so an interactive capture and a crawled one are indistinguishable
     * downstream — including dedup by fingerprint.
     */
    suspend fun capture(id: String, suggestedSlug: String): SnapshotResult {
        val entry = entry(id)
        val frame = entry.lock.withLock { readFrame(entry, id) }
        entry.lastUsedAt = clock()
        entry.captureCount.incrementAndGet()

        val manifest = ScreenCapture.buildManifest(frame.xml, slugify(suggestedSlug))
        val screenshotBlob = blobStore.put(frame.png)
        val pageSourceBlob = blobStore.put(frame.xml.toByteArray())
        return ingestor.ingest(entry.appVersionId, manifest, frame.png, screenshotBlob, pageSourceBlob)
    }

    /**
     * Capture a screen that does not fit on the screen: read it, scroll, read again, until
     * it stops yielding elements it has not already given up. Every frame lands in the view
     * the first one created, so the result is one view holding the union of what the whole
     * screen contains.
     *
     * Three things make this safe to put behind a button:
     *
     *  - **The first frame routes by fingerprint like any capture**, so pressing this on a
     *    screen already in the repository adds to that view rather than forking it. Later
     *    frames route by view id, because scrolling changes the fingerprint the moment the
     *    hierarchy's shape changes and routing them by fingerprint would scatter one screen
     *    across several views.
     *  - **A frame that shares nothing with the view ends the loop and is discarded.** The
     *    swipe went somewhere instead of scrolling, and fusing two screens into one view is
     *    far worse than stopping early with a partial one.
     *  - **The screenshot is the first frame's.** It is the top of the screen, which is what
     *    the screen looks like when a test arrives at it. Element boxes for rows further
     *    down will not line up with it — that wants the stitched tall screenshot, which is
     *    a separate piece of work.
     *
     * The whole loop holds the session's lock: a WebDriver is not thread-safe, and a
     * capture interleaved with these swipes would read a hierarchy from the wrong offset.
     */
    suspend fun captureScrolling(id: String, suggestedSlug: String, maxFrames: Int): ScrollCaptureResult {
        val entry = entry(id)
        val frames = maxFrames.coerceIn(1, MAX_FRAMES_CEILING)

        return entry.lock.withLock {
            val first = readFrame(entry, id)
            val firstManifest = ScreenCapture.buildManifest(first.xml, slugify(suggestedSlug))
            val seed = ingestor.ingest(
                entry.appVersionId,
                firstManifest,
                first.png,
                blobStore.put(first.png),
                blobStore.put(first.xml.toByteArray()),
            )
            entry.captureCount.incrementAndGet()

            var added = seed.elementsAdded
            var usage = seed.tokenUsage
            var captured = 1
            var stop = ScrollCaptureStop.FRAME_LIMIT
            val stitcher = ScrollStitcher(first.png, firstManifest.elements)

            while (captured < frames) {
                withContext(Dispatchers.IO) { entry.driver.scrollDown(SCROLL_PERCENT) }
                val frame = readFrame(entry, id)
                val manifest = ScreenCapture.buildManifest(frame.xml, slugify(suggestedSlug))

                // Where this frame sits on the tall screenshot, measured from what it has in
                // common with the frame before. Unknowable means the same thing to the
                // stitcher as no overlap means to ingest: this is not the same screen.
                val offset = stitcher.addFrame(frame.png, manifest.elements)
                if (offset == null) {
                    log.info("scrolling capture of view {} left the screen at frame {}", seed.viewId, captured)
                    stop = ScrollCaptureStop.LEFT_THE_SCREEN
                    break
                }

                // Elements are stored in canvas space, so a box drawn on the tall screenshot
                // lands where the element actually is. Shifting here rather than at ingest
                // keeps the repository ignorant of scrolling: it stores what it is handed.
                val merged = ingestor.mergeFrame(seed.viewId, manifest.shiftedBy(offset), frame.png)
                if (merged == null) {
                    log.info("scrolling capture of view {} left the screen at frame {}", seed.viewId, captured)
                    stop = ScrollCaptureStop.LEFT_THE_SCREEN
                    break
                }
                captured++
                entry.captureCount.incrementAndGet()
                added += merged.elementsAdded
                usage = merged.usage?.let { u -> usage?.plus(u) ?: u } ?: usage

                // Nothing new means the bottom, or a scroll that did not move anything.
                // Either way there is no reason to keep scrolling at it.
                if (merged.elementsAdded == 0) {
                    stop = ScrollCaptureStop.EXHAUSTED
                    break
                }
            }

            // Last, and never fatal: the elements are the capture, the picture is how it gets
            // read. A stitch that cannot be trusted leaves the first frame in place, which is
            // exactly what this looked like before stitching existed.
            val stitched = withContext(Dispatchers.IO) { stitcher.render() }
            if (stitched != null) {
                repo.setScreenshotBlob(seed.viewId, blobStore.put(stitched))
            } else if (captured > 1) {
                log.warn("scrolling capture of view {} could not be stitched; keeping frame one", seed.viewId)
            }

            entry.lastUsedAt = clock()
            log.info(
                "scrolling capture of view {}: {} frame(s), {} element(s) added, stopped {}",
                seed.viewId, captured, added, stop,
            )
            ScrollCaptureResult(
                viewId = seed.viewId,
                created = seed.created,
                fingerprint = seed.fingerprint,
                framesCaptured = captured,
                elementsAdded = added,
                stoppedBecause = stop,
                tokenUsage = usage,
            )
        }
    }

    private class Frame(val xml: String, val png: ByteArray)

    /**
     * Every box moved down the canvas by how far the screen has scrolled. Pinned chrome is
     * shifted too, which is wrong for it — but chrome is captured by the first frame and
     * matched by identity thereafter, so ingest never writes these bounds. It only reaches
     * elements this frame is the first to see, and those are content.
     */
    private fun SnapshotManifest.shiftedBy(offset: Int): SnapshotManifest =
        if (offset == 0) this else copy(
            elements = elements.map { element ->
                val box = element.boundingBox ?: return@map element
                element.copy(boundingBox = box.copy(y = box.y + offset))
            },
        )

    /** Caller holds the lock. Faults are the operator's to act on, so they keep their type. */
    private suspend fun readFrame(entry: Entry, id: String): Frame = withContext(Dispatchers.IO) {
        try {
            Frame(entry.driver.pageSource(), entry.driver.screenshotPng())
        } catch (e: DeviceSessionException) {
            throw e
        } catch (e: Exception) {
            throw DeviceSessionException("capture failed on session $id: ${e.message}", e)
        }
    }

    suspend fun end(id: String) {
        val entry = sessions.remove(id) ?: throw NotFoundException("device session $id not found")
        quietly(entry)
    }

    /** Best-effort cleanup so a dropped browser tab doesn't strand a device indefinitely. */
    suspend fun reapIdle() {
        val cutoff = clock() - idleTimeoutMillis
        sessions.values.filter { it.lastUsedAt < cutoff }.forEach { entry ->
            if (sessions.remove(entry.id) != null) {
                log.info("reaping idle device session {}", entry.id)
                quietly(entry)
            }
        }
    }

    /**
     * Called from the process shutdown hook. A leaked driver holds the device hostage,
     * and a leaked Appium server keeps the port — so sessions go first, then whatever
     * the factory itself started.
     */
    fun closeAllBlocking() {
        sessions.keys.toList().forEach { id ->
            sessions.remove(id)?.let {
                runCatching { it.driver.quit() }
                    .onFailure { e -> log.warn("failed to quit device session {}: {}", id, e.message) }
            }
        }
        runCatching { driverFactory.shutdown() }
            .onFailure { log.warn("failed to shut down the driver factory: {}", it.message) }
    }

    private suspend fun quietly(entry: Entry) {
        withContext(Dispatchers.IO) {
            runCatching { entry.driver.quit() }
                .onFailure { log.warn("failed to quit device session {}: {}", entry.id, it.message) }
        }
    }

    /**
     * A session that was reaped, ended, or lost to a restart is a 404 rather than a
     * device fault — the browser is holding an id the server no longer has.
     */
    private fun entry(id: String): Entry =
        sessions[id] ?: throw NotFoundException("device session $id not found or already closed")

    companion object {
        const val DEFAULT_IDLE_TIMEOUT_MILLIS: Long = 30 * 60 * 1000

        /**
         * Less than a screen, so consecutive frames overlap. The overlap is not a nicety:
         * an empty intersection is what tells the loop it has left the screen, and a full
         * screenful per swipe would make that signal fire on a legitimate scroll.
         */
        const val SCROLL_PERCENT: Double = 0.6

        /** However much a caller asks for. One session is holding one device the whole time. */
        const val MAX_FRAMES_CEILING: Int = 40
    }
}
