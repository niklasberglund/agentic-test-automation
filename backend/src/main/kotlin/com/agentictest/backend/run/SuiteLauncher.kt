package com.agentictest.backend.run

import org.slf4j.LoggerFactory
import java.nio.file.Files
import java.nio.file.Path
import java.util.ArrayDeque
import java.util.concurrent.TimeUnit

/** A conflict over a resource that is single-occupancy — the device, or the suite. Mapped to 409. */
class ConflictException(message: String) : RuntimeException(message)

/** Config was never going to work; say so before spawning anything. Mapped to 400. */
class SuiteConfigException(message: String) : RuntimeException(message)

/**
 * Owns the *process* the suite runs in, the way [com.agentictest.backend.device.AppiumServerManager]
 * owns the Appium server process.
 *
 * The backend spawns `./gradlew :samples:e2e-tests:e2eTest` and does nothing else: the suite
 * discovers its own Markdown, loads its own tools through `ServiceLoader`, opens its own Appium
 * session and reports its runs over HTTP exactly as it does when a human types the command. No
 * plan step is ever executed in this process, and no tool is ever loaded into it — a tool needs
 * its domain's SDK and credentials, which live on the test classpath, and reaching for them here
 * would be the end of "tools run in the test process".
 *
 * That the backend can do this at all is the same assumption Appium auto-start already makes: it
 * runs on the machine the device is plugged into.
 *
 * **One process at a time.** There is one device, and two suites on it is not a thing. The other
 * claimant on that device is [com.agentictest.backend.device.DeviceSessionService], so the guard
 * has to run both ways — see `LaunchService.start` and `deviceSessionRoutes`.
 */
class SuiteLauncher(
    private val projectDir: Path = defaultProjectDir(),
    private val gradleTask: String = System.getenv("SUITE_GRADLE_TASK") ?: DEFAULT_TASK,
    private val backendPort: String = System.getenv("PORT") ?: "8080",
    /**
     * Injected so tests can spawn `/bin/sh` instead of Gradle. Everything below the command —
     * the single-occupancy guard, draining, the exit callback — is what is worth testing, and
     * none of it should need a JDK toolchain and a device in CI.
     */
    private val commandBuilder: (SuiteRequest) -> List<String> = ::gradleCommand,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val lock = Any()

    @Volatile
    private var live: Live? = null

    private class Live(
        val launchId: String,
        val process: Process,
        val output: OutputTail,
    )

    /** What the child needs to know. All of it reaches the suite as environment. */
    data class SuiteRequest(
        val launchId: String,
        val appName: String,
        val appVersionLabel: String,
        val tags: String?,
        val gradleTask: String,
    )

    /** True while a spawned suite is running — the guard the device-session route reads. */
    fun isRunning(): Boolean = live?.process?.isAlive == true

    /** The launch id of the running suite, for an error message that names the conflict. */
    fun runningLaunchId(): String? = live?.takeIf { it.process.isAlive }?.launchId

    /**
     * Spawns the suite. [onExit] fires on a daemon thread when the process ends and is where the
     * launch row gets its `finished_at`/`exit_code`.
     *
     * Throws [ConflictException] if one is already running and [SuiteConfigException] if the
     * configured directory could not hold a Gradle build — a misconfiguration should read as one,
     * not as a process that failed to start for reasons unknown.
     */
    fun start(
        launchId: String,
        appName: String,
        appVersionLabel: String,
        tags: String?,
        onExit: (exitCode: Int) -> Unit,
    ): String {
        synchronized(lock) {
            runningLaunchId()?.let {
                throw ConflictException("test run $it is still running — stop it before starting another")
            }
            val command = commandBuilder(
                SuiteRequest(launchId, appName, appVersionLabel, tags, gradleTask),
            )
            verifyProjectDir(command)

            val builder = ProcessBuilder(command)
                .directory(projectDir.toFile())
                .redirectErrorStream(true)
            builder.environment().apply {
                put("AGENTIC_LAUNCH_ID", launchId)
                put("APP_NAME", appName)
                put("APP_VERSION", appVersionLabel)
                put("BACKEND_URL", "http://127.0.0.1:$backendPort")
            }

            val process = try {
                builder.start()
            } catch (e: Exception) {
                throw SuiteConfigException(
                    "could not start the suite in $projectDir: ${e.message}",
                )
            }

            val tail = OutputTail()
            drain(process, tail, launchId)
            live = Live(launchId, process, tail)
            log.info("launch {}: started `{}` in {}", launchId, command.joinToString(" "), projectDir)

            process.onExit().thenAccept { finished ->
                val code = finished.exitValue()
                log.info("launch {}: suite exited with {}", launchId, code)
                runCatching { onExit(code) }
                    .onFailure { log.warn("launch {}: recording the exit failed: {}", launchId, it.message) }
            }
            return command.joinToString(" ")
        }
    }

    /**
     * Kills the running suite. A hung suite holds the device, and the way out of that must not be
     * restarting the backend.
     */
    fun stop(launchId: String? = null) {
        synchronized(lock) {
            val current = live ?: return
            if (launchId != null && current.launchId != launchId) return
            if (!current.process.isAlive) return
            log.info("launch {}: stopping the suite", current.launchId)
            current.process.destroy()
            if (!current.process.waitFor(STOP_GRACE_SECONDS, TimeUnit.SECONDS)) {
                current.process.destroyForcibly()
            }
        }
    }

    /** Whatever this process started, this process stops — same rule as the Appium server. */
    fun stopAll() = stop()

    /** The last few hundred lines the given launch printed, or empty if it is not the live one. */
    fun outputTail(launchId: String): List<String> =
        live?.takeIf { it.launchId == launchId }?.output?.lines() ?: emptyList()

    /**
     * The pipe has to be read or it fills and the child wedges — which on a Gradle build happens
     * within seconds. Since it is being read anyway, the last few hundred lines are kept: they are
     * the only account of a suite that died before it could report a single run.
     */
    private fun drain(process: Process, tail: OutputTail, launchId: String) {
        Thread({
            runCatching {
                process.inputStream.bufferedReader().forEachLine { line ->
                    tail.add(line)
                    log.debug("launch {}: {}", launchId, line)
                }
            }.onFailure { log.debug("launch {}: output stream closed: {}", launchId, it.message) }
        }, "suite-output-$launchId").apply { isDaemon = true }.start()
    }

    /**
     * The wrapper check keys off the command rather than off which builder produced it: a test
     * spawning `/bin/sh` needs no Gradle wrapper, and "does this command need one" is a question
     * the command itself answers.
     */
    private fun verifyProjectDir(command: List<String>) {
        if (!Files.isDirectory(projectDir)) {
            throw SuiteConfigException(
                "SUITE_PROJECT_DIR points at $projectDir, which is not a directory",
            )
        }
        if (command.firstOrNull() != "./$WRAPPER") return
        if (!Files.isRegularFile(projectDir.resolve(WRAPPER))) {
            throw SuiteConfigException(
                "no $WRAPPER in $projectDir — set SUITE_PROJECT_DIR to the repository root, " +
                    "which is where the Gradle wrapper lives",
            )
        }
    }

    private companion object {
        const val DEFAULT_TASK = ":samples:e2e-tests:e2eTest"
        const val WRAPPER = "gradlew"
        const val STOP_GRACE_SECONDS = 10L
    }
}

/**
 * `--console=plain` because the tail is read as text, and Gradle's rich console is a stream of
 * cursor-movement escapes that turns into hundreds of unreadable lines.
 *
 * `--rerun-tasks` is deliberately **not** passed: `e2eTest` already sets
 * `outputs.upToDateWhen { false }`, so it re-runs on its own, and forcing it here would rebuild
 * every module on every press of the button.
 */
/**
 * `SUITE_PROJECT_DIR` if set; otherwise the nearest ancestor of the working directory holding a
 * Gradle wrapper.
 *
 * The walk is not a convenience. `./gradlew :backend:run` runs the backend with its working
 * directory at `backend/` — which is why `DATA_DIR` lands in `backend/data` — so taking the
 * working directory literally would make the documented way of starting the backend the one way
 * the button could never work.
 */
private fun defaultProjectDir(): Path {
    System.getenv("SUITE_PROJECT_DIR")?.takeIf { it.isNotBlank() }?.let {
        return Path.of(it).toAbsolutePath().normalize()
    }
    var candidate: Path? = Path.of("").toAbsolutePath().normalize()
    while (candidate != null) {
        if (Files.isRegularFile(candidate.resolve("gradlew"))) return candidate
        candidate = candidate.parent
    }
    return Path.of("").toAbsolutePath().normalize()
}

internal fun gradleCommand(request: SuiteLauncher.SuiteRequest): List<String> = buildList {
    add("./gradlew")
    add(request.gradleTask)
    add("--console=plain")
    request.tags?.takeIf { it.isNotBlank() }?.let { add("-Dagentic.tags=$it") }
}

/** A bounded ring of the most recent output lines. Bounded because a Gradle build is chatty. */
private class OutputTail(private val limit: Int = 500) {
    private val lines = ArrayDeque<String>()

    @Synchronized
    fun add(line: String) {
        if (lines.size == limit) lines.removeFirst()
        lines.addLast(line)
    }

    @Synchronized
    fun lines(): List<String> = lines.toList()
}
