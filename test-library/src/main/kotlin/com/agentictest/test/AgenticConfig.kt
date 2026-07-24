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
    val healAttempts: Int,
    val appCapabilities: Map<String, String>,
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
                healAttempts = get("healAttempts", "HEAL_ATTEMPTS", "2").toInt(),
                appCapabilities = props.stringPropertyNames()
                    .filter { it.startsWith("cap.") }
                    .associate { it.removePrefix("cap.") to props.getProperty(it) },
            )
        }
    }
}
