// Pure Kotlin (no Android): ports of @pharmatrack/core, unit-tested on the JVM
// against packages/core/fixtures (ADR-022 "Keeping Kotlin and core in agreement").
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    // QR codes for receipts (drawn as a raster image, never GS ( k).
    implementation(libs.zxing.core)
    // Sale payloads are built as JSON here so web and Android share one shape.
    api(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.serialization.json)
}

tasks.test {
    val fixtures = rootProject.layout.projectDirectory.dir("../../packages/core/fixtures").asFile
    inputs.dir(fixtures)
    systemProperty("pt.fixtures", fixtures.absolutePath)
}
