plugins {
    alias(libs.plugins.kotlin.serialization)
    application
}

dependencies {
    implementation(project(":core-model"))
    // ScreenCapture: the page-source -> manifest step is shared with the crawler CLI.
    implementation(project(":crawler-core"))
    implementation(libs.appium.java.client)
    implementation(libs.kotlinx.coroutines.core)

    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.netty)
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.server.call.logging)
    implementation(libs.ktor.server.status.pages)
    implementation(libs.ktor.server.cors)
    implementation(libs.ktor.serialization.json)

    implementation(libs.exposed.core)
    implementation(libs.exposed.jdbc)
    implementation(libs.flyway.core)
    implementation(libs.hikari)
    runtimeOnly(libs.sqlite.jdbc)

    implementation(libs.anthropic.java)
    implementation(libs.jackson.annotations)

    implementation(libs.slf4j.api)
    runtimeOnly(libs.logback.classic)

    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.ktor.client.core)
}

application {
    mainClass.set("com.agentictest.backend.ApplicationKt")
}
