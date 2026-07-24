rootProject.name = "agentic-testing-framework"

include(
    ":core-model",
    ":backend",
    ":crawler-core",
    ":crawler-cli",
    ":test-library",
    ":samples:e2e-tests",
)

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}
