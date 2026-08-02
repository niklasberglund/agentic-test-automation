// The M1 proof suite. Authors add `*.test.md` files under src/test/resources/tests;
// E2eTests.kt is the one-line @TestFactory reference and never changes.
dependencies {
    testImplementation(project(":test-library"))
    testRuntimeOnly(libs.logback.classic)
}

// `test` runs only what needs no hardware — currently the parsing inside the sample domain
// tools, which is the part of a tool like that which actually breaks and the part an
// end-to-end run is worst at catching (a wrong parse still returns a plausible string).
//
// The Markdown suite is excluded from it because it needs a real phone, a running backend and
// an OPENROUTER_API_KEY. It lives in `e2eTest` and is not part of `./gradlew build`.
tasks.named<Test>("test") {
    filter {
        excludeTestsMatching("com.agentictest.samples.E2eTests")
        // This module may legitimately have no device-free tests at some point.
        isFailOnNoMatchingTests = false
    }
}

tasks.register<Test>("e2eTest") {
    description = "Runs the Markdown e2e suite against Appium (needs a device + backend)."
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    filter { includeTestsMatching("com.agentictest.samples.E2eTests") }
    outputs.upToDateWhen { false }
}
