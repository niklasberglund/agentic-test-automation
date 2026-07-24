dependencies {
    api(project(":core-model"))

    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.cio)
}
