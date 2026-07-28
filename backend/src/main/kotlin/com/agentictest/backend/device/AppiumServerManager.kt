package com.agentictest.backend.device

import io.appium.java_client.service.local.AppiumDriverLocalService
import io.appium.java_client.service.local.AppiumServiceBuilder
import io.appium.java_client.service.local.flags.GeneralServerFlag
import org.slf4j.LoggerFactory
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI

/**
 * Owns the Appium *server process* the way [DeviceSessionService] owns the sessions on
 * it, so nobody has to keep a spare terminal running `appium`.
 *
 * The rules it follows:
 *  - A server already answering at the target URL is used as-is. An operator running
 *    their own `appium` (with their own logging and flags) must not have it fought over.
 *  - Only a loopback URL is ever spawned. A remote Appium host is somebody else's
 *    machine, and pretending otherwise would just fail later and more confusingly.
 *  - Whatever this process starts, this process stops — see [stop].
 *
 * That the backend can do this at all reflects what the feature already assumes: it runs
 * on the machine the device is plugged into.
 */
class AppiumServerManager(
    private val autoStart: Boolean = System.getenv("APPIUM_AUTOSTART")?.toBooleanStrictOrNull() ?: true,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val lock = Any()

    @Volatile
    private var managed: AppiumDriverLocalService? = null

    /** Blocking; callers are already on an IO dispatcher. Safe to call concurrently. */
    fun ensureRunning(appiumUrl: String) {
        if (isReachable(appiumUrl)) return

        synchronized(lock) {
            // Another thread may have started it while we waited on the lock.
            if (isReachable(appiumUrl)) return

            if (!autoStart) {
                throw DeviceSessionException(
                    "no Appium server is responding at $appiumUrl and auto-start is off " +
                        "(APPIUM_AUTOSTART=false) — start one with `appium`.",
                )
            }
            if (!isLoopback(appiumUrl)) {
                throw DeviceSessionException(
                    "no Appium server is responding at $appiumUrl — it is not a local " +
                        "address, so it has to be started on that host.",
                )
            }
            start(appiumUrl)
        }
    }

    private fun start(appiumUrl: String) {
        val port = URI(appiumUrl).port.takeIf { it > 0 } ?: DEFAULT_PORT
        log.info("no Appium server on {}; starting a managed one", appiumUrl)

        val service = try {
            AppiumDriverLocalService.buildService(
                AppiumServiceBuilder()
                    .withIPAddress(LOOPBACK)
                    .usingPort(port)
                    .withArgument(GeneralServerFlag.LOG_LEVEL, "info")
                    .withArgument(GeneralServerFlag.SESSION_OVERRIDE),
            )
        } catch (e: Exception) {
            throw DeviceSessionException(explainStartFailure(e), e)
        }

        try {
            service.start()
        } catch (e: Exception) {
            runCatching { service.stop() }
            throw DeviceSessionException(explainStartFailure(e), e)
        }

        if (!service.isRunning) {
            runCatching { service.stop() }
            throw DeviceSessionException("the managed Appium server exited immediately after starting")
        }

        managed = service
        log.info("managed Appium server listening on {}", service.url)
    }

    /**
     * The failure that actually happens on a fresh machine is "appium isn't installed",
     * and java-client reports it as a node/JS-path problem. Say the useful thing.
     */
    private fun explainStartFailure(e: Exception): String {
        val reason = e.message?.lineSequence()?.firstOrNull()?.trim().orEmpty()
        return "could not start a local Appium server" +
            (if (reason.isEmpty()) "" else ": $reason") +
            ". Install it with `npm i -g appium` and add the driver with " +
            "`appium driver install uiautomator2`, or start a server yourself and " +
            "point the session at it."
    }

    /** Stops only a server this process started; an external one is left alone. */
    fun stop() {
        synchronized(lock) {
            managed?.let {
                log.info("stopping managed Appium server")
                runCatching { it.stop() }.onFailure { e -> log.warn("failed to stop it: {}", e.message) }
            }
            managed = null
        }
    }

    private fun isReachable(appiumUrl: String): Boolean = runCatching {
        val connection = URI(appiumUrl.trimEnd('/') + "/status").toURL()
            .openConnection() as HttpURLConnection
        connection.connectTimeout = PROBE_TIMEOUT_MILLIS
        connection.readTimeout = PROBE_TIMEOUT_MILLIS
        try {
            connection.responseCode in 200..499
        } finally {
            connection.disconnect()
        }
    }.getOrDefault(false)

    private fun isLoopback(appiumUrl: String): Boolean = runCatching {
        InetAddress.getByName(URI(appiumUrl).host).isLoopbackAddress
    }.getOrDefault(false)

    private companion object {
        const val DEFAULT_PORT = 4723
        const val LOOPBACK = "127.0.0.1"
        const val PROBE_TIMEOUT_MILLIS = 2_000
    }
}
