package com.agentictest.backend.device

import com.agentictest.backend.naming.SnapshotIngestor
import com.agentictest.backend.repo.BlobStore
import com.agentictest.backend.repo.NotFoundException
import com.agentictest.backend.repo.RepositoryService
import com.agentictest.crawler.ScreenCapture
import com.agentictest.crawler.slugify
import com.agentictest.model.CreateDeviceSessionRequest
import com.agentictest.model.DeviceSessionDto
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
        val (xml, png) = entry.lock.withLock {
            withContext(Dispatchers.IO) {
                try {
                    entry.driver.pageSource() to entry.driver.screenshotPng()
                } catch (e: DeviceSessionException) {
                    throw e
                } catch (e: Exception) {
                    throw DeviceSessionException("capture failed on session $id: ${e.message}", e)
                }
            }
        }
        entry.lastUsedAt = clock()
        entry.captureCount.incrementAndGet()

        val manifest = ScreenCapture.buildManifest(xml, slugify(suggestedSlug))
        val screenshotBlob = blobStore.put(png)
        val pageSourceBlob = blobStore.put(xml.toByteArray())
        return ingestor.ingest(entry.appVersionId, manifest, png, screenshotBlob, pageSourceBlob)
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
    }
}
