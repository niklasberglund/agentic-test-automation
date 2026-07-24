plugins {
    alias(libs.plugins.kotlin.serialization)
}

// The wire contract: kotlinx-serialization only. No Ktor, Appium, or Anthropic deps here.
dependencies {
    api(libs.kotlinx.serialization.json)
}
