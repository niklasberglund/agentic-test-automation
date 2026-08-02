package com.agentictest.test

import java.util.Properties

/**
 * Runtime configuration. `appVersion` is the version under test — always run config, never authored
 * in the Markdown. Sourced from `agentic-test.properties` on the classpath, overridable by env vars
 * (UPPER_SNAKE, e.g. BACKEND_URL, APP_VERSION).
 */
data class AgenticConfig(
    val backendUrl: String,
    val appName: String,
    val appVersion: String,
    val appiumUrl: String,
    val testsDir: String,
    val appCapabilities: Map<String, String>,
    /**
     * The invocation this suite belongs to, set by whoever started it — today the backend, when
     * the suite is spawned from the web UI. **Env only, with no properties key**: a launch id is
     * never authored, and a stale one committed to a properties file would attach a run to
     * somebody else's launch.
     *
     * Null when the suite was started by hand, which is the ad-hoc path and is permanent.
     */
    val launchId: String? = null,
) {
    companion object {
        fun load(): AgenticConfig {
            val props = Properties()
            AgenticConfig::class.java.classLoader.getResourceAsStream("agentic-test.properties")?.use { props.load(it) }

            fun get(key: String, envKey: String, default: String? = null): String =
                System.getenv(envKey) ?: props.getProperty(key) ?: default
                    ?: error("missing config '$key' (set property $key or env $envKey)")

            return AgenticConfig(
                backendUrl = get("backendUrl", "BACKEND_URL", "http://localhost:8080"),
                appName = get("appName", "APP_NAME"),
                appVersion = get("appVersion", "APP_VERSION"),
                appiumUrl = get("appiumUrl", "APPIUM_URL", "http://127.0.0.1:4723"),
                testsDir = get("testsDir", "TESTS_DIR", "src/test/resources/tests"),
                appCapabilities = props.stringPropertyNames()
                    .filter { it.startsWith("cap.") }
                    .associate { it.removePrefix("cap.") to props.getProperty(it) },
                launchId = System.getenv("AGENTIC_LAUNCH_ID")?.takeIf { it.isNotBlank() },
            )
        }
    }
}
