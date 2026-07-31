dependencies {
    api(project(":core-model"))

    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.cio)
    // Stitching is measurement, and a capture that comes out wrong is unreadable without
    // knowing what each frame measured.
    implementation(libs.slf4j.api)
}
