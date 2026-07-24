plugins {
    application
}

dependencies {
    implementation(project(":crawler-core"))

    implementation(libs.clikt)
    implementation(libs.appium.java.client)
    implementation(libs.kotlinx.coroutines.core)

    runtimeOnly(libs.logback.classic)
}

application {
    applicationName = "crawl"
    mainClass.set("com.agentictest.crawler.cli.MainKt")
}
