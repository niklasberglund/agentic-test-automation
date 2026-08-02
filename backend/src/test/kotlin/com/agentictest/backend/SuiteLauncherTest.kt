package com.agentictest.backend

import com.agentictest.backend.run.ConflictException
import com.agentictest.backend.run.SuiteConfigException
import com.agentictest.backend.run.SuiteLauncher
import com.agentictest.backend.run.gradleCommand
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The launcher against `/bin/sh` rather than Gradle.
 *
 * Everything worth pinning here — single occupancy, draining, the exit callback, killing a hung
 * child — is about owning a process, and none of it should need a JDK toolchain, a device or an
 * API key to run in CI. That is why the command is a constructor argument.
 */
class SuiteLauncherTest {

    private fun launcher(vararg script: String) = SuiteLauncher(
        projectDir = Files.createTempDirectory("suite-launcher"),
        commandBuilder = { listOf("/bin/sh", "-c", script.joinToString("; ")) },
    )

    private fun start(launcher: SuiteLauncher, onExit: (Int) -> Unit = {}): Int {
        val done = CountDownLatch(1)
        var code = -1
        launcher.start("launch_1", "demo", "1.0", null) {
            code = it
            onExit(it)
            done.countDown()
        }
        assertTrue(done.await(20, TimeUnit.SECONDS), "the suite never exited")
        return code
    }

    @Test
    fun `the exit code of the suite reaches the callback`() {
        val launcher = launcher("exit 3")
        assertEquals(3, start(launcher))
    }

    @Test
    fun `what the suite printed is kept, and it is the only account of one that reported nothing`() {
        val launcher = launcher("echo first", "echo second >&2", "exit 1")
        start(launcher)
        // stderr is merged deliberately: a build that fails says why on stderr, and a tail that
        // dropped it would show a launch failing in silence.
        assertEquals(listOf("first", "second"), launcher.outputTail("launch_1"))
    }

    @Test
    fun `the launch id and app version reach the suite as environment`() {
        val launcher = SuiteLauncher(
            projectDir = Files.createTempDirectory("suite-launcher"),
            commandBuilder = {
                listOf("/bin/sh", "-c", "echo \$AGENTIC_LAUNCH_ID \$APP_NAME \$APP_VERSION")
            },
        )
        start(launcher)
        assertEquals(listOf("launch_1 demo 1.0"), launcher.outputTail("launch_1"))
    }

    @Test
    fun `only one suite runs at a time — there is only one device`() {
        val launcher = launcher("sleep 20")
        launcher.start("launch_1", "demo", "1.0", null) {}
        try {
            val failure = assertThrows<ConflictException> {
                launcher.start("launch_2", "demo", "1.0", null) {}
            }
            assertTrue(failure.message!!.contains("launch_1"), "the message should name the conflict")
        } finally {
            launcher.stop()
        }
    }

    @Test
    fun `stopping kills a suite that would otherwise hold the device`() {
        val launcher = launcher("sleep 60")
        val done = CountDownLatch(1)
        launcher.start("launch_1", "demo", "1.0", null) { done.countDown() }
        assertTrue(launcher.isRunning())

        launcher.stop("launch_1")

        assertTrue(done.await(20, TimeUnit.SECONDS), "the process outlived stop()")
        assertFalse(launcher.isRunning())
    }

    @Test
    fun `stopping a different launch leaves the running one alone`() {
        val launcher = launcher("sleep 20")
        launcher.start("launch_1", "demo", "1.0", null) {}
        try {
            launcher.stop("launch_2")
            assertTrue(launcher.isRunning(), "an id that is not the live one must not kill it")
        } finally {
            launcher.stop()
        }
    }

    @Test
    fun `a project directory with no wrapper is a configuration error, not a process failure`() {
        val launcher = SuiteLauncher(projectDir = Files.createTempDirectory("no-wrapper"))
        val failure = assertThrows<SuiteConfigException> {
            launcher.start("launch_1", "demo", "1.0", null) {}
        }
        assertTrue(failure.message!!.contains("SUITE_PROJECT_DIR"), "it should say what to set")
    }

    @Test
    fun `the tag selection reaches Gradle as the flag the suite already reads`() {
        val request = SuiteLauncher.SuiteRequest("launch_1", "demo", "1.0", "smoke", ":e2eTest")
        assertEquals(
            listOf("./gradlew", ":e2eTest", "--console=plain", "-Dagentic.tags=smoke"),
            gradleCommand(request),
        )
        // No selection is no flag at all. The suite reads a blank one as "run everything"
        // anyway, so this is about the command line saying what was actually asked for —
        // `trigger` is stored from it, and it is the record of what this launch ran.
        assertEquals(
            listOf("./gradlew", ":e2eTest", "--console=plain"),
            gradleCommand(request.copy(tags = null)),
        )
        assertEquals(
            listOf("./gradlew", ":e2eTest", "--console=plain"),
            gradleCommand(request.copy(tags = "  ")),
        )
    }
}
