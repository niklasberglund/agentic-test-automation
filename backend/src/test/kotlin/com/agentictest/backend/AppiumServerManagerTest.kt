package com.agentictest.backend

import com.agentictest.backend.device.AppiumServerManager
import com.agentictest.backend.device.DeviceSessionException
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.net.InetSocketAddress

/**
 * The spawn path needs a real `appium` binary, so it is exercised manually against a
 * device. What is worth pinning here are the guards around it — the cases where the
 * manager must *not* start a process.
 */
class AppiumServerManagerTest {

    /** Stands in for an Appium server already listening: only `/status` has to answer. */
    private fun withStubServer(block: (url: String) -> Unit) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/status") { exchange ->
            val body = """{"value":{"ready":true}}""".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            block("http://127.0.0.1:${server.address.port}")
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `an already-running server is used as is`() {
        withStubServer { url ->
            val manager = AppiumServerManager(autoStart = true)
            manager.ensureRunning(url) // must not throw and must not spawn anything
            manager.stop()
        }
    }

    @Test
    fun `auto-start off reports the opt-out rather than spawning`() {
        val manager = AppiumServerManager(autoStart = false)
        val error = assertThrows<DeviceSessionException> {
            manager.ensureRunning("http://127.0.0.1:1") // nothing listens on port 1
        }
        assertTrue(error.message!!.contains("APPIUM_AUTOSTART"), "got: ${error.message}")
    }

    @Test
    fun `a remote host is never spawned locally`() {
        val manager = AppiumServerManager(autoStart = true)
        val error = assertThrows<DeviceSessionException> {
            manager.ensureRunning("http://192.0.2.1:4723") // TEST-NET-1, unroutable
        }
        assertTrue(error.message!!.contains("not a local"), "got: ${error.message}")
    }

    @Test
    fun `stopping without having started anything is a no-op`() {
        AppiumServerManager(autoStart = true).stop()
    }
}
