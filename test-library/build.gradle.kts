dependencies {
    api(project(":core-model"))

    // The test library is consumed from test source sets, so JUnit is an `api` dependency.
    api(platform(libs.junit.bom))
    api(libs.junit.jupiter.api)

    implementation(libs.appium.java.client)
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.cio)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.commonmark)
    implementation(libs.snakeyaml)
    implementation(libs.slf4j.api)

    // Lets PlanClient be driven by a scripted HTTP engine, so the runner's reporting and
    // failure-capture paths are testable without a backend.
    testImplementation(libs.ktor.client.mock)

    testRuntimeOnly(libs.logback.classic)
}
