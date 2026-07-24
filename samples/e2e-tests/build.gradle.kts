// The M1 proof suite. Authors add `*.test.md` files under src/test/resources/tests;
// E2eTests.kt is the one-line @TestFactory reference and never changes.
dependencies {
    testImplementation(project(":test-library"))
    testRuntimeOnly(libs.logback.classic)
}

tasks.withType<Test>().configureEach {
    // Requires a running Appium server, an emulator, and the backend. Excluded from
    // `./gradlew build`; run explicitly with `./gradlew :samples:e2e-tests:e2eTest`.
    enabled = false
}

tasks.register<Test>("e2eTest") {
    description = "Runs the Markdown e2e suite against Appium (needs a device + backend)."
    group = "verification"
    enabled = true
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform()
    outputs.upToDateWhen { false }
}
