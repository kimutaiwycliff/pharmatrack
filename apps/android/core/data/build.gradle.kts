// Network (OkHttp + kotlinx.serialization), secrets, settings and the
// repositories screens use (ADR-022 core:network + core:data, one module
// until it grows).
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

// Room schemas are committed so migrations can be tested (ADR-022).
room { schemaDirectory("$projectDir/schemas") }

android {
    namespace = "co.ke.pharmatrack.data"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        minSdk = 24
        consumerProguardFiles("consumer-rules.pro")
    }
    // java.time on Android 7 (minSdk 24).
    compileOptions { isCoreLibraryDesugaringEnabled = true }
    testOptions { unitTests.isReturnDefaultValues = true; unitTests.isIncludeAndroidResources = true }
}

kotlin { jvmToolchain(17) }

dependencies {
    api(project(":core:domain"))
    api(libs.okhttp)
    api(libs.kotlinx.serialization.json)
    api(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.datastore.preferences)
    // Offline PIN switching checks the server's bcrypt hashes on the phone.
    implementation(libs.bcrypt)
    api(libs.room.runtime)
    api(libs.room.ktx)
    ksp(libs.room.compiler)
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
}
