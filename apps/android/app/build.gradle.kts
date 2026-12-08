import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// ADR-022 — release signing. The production key is the SAME keystore EAS used
// for the Expo app (cert SHA-256 dfa0c04a…0b8a); without it 2.0 can't install
// over 1.x. Looked up, in order: $PT_KEYSTORE_PROPERTIES (CI writes it from
// secrets), then ~/.pharmatrack-keys/keystore.properties (owner's machine).
// Never commit the keystore or its properties file.
val keystoreProps: Properties? = listOfNotNull(
    System.getenv("PT_KEYSTORE_PROPERTIES"),
    "${System.getProperty("user.home")}/.pharmatrack-keys/keystore.properties",
).map(::File).firstOrNull { it.isFile }?.let { f -> Properties().apply { f.inputStream().use(::load) } }

// EAS auto-incremented the Expo app's versionCode to 29 (v1.3.0-29). Native
// builds must always be higher; pass -PptVersionCode=… for real releases.
val ptVersionCode = (findProperty("ptVersionCode") as String?)?.toInt() ?: 100
val ptVersionName = (findProperty("ptVersionName") as String?) ?: "2.0.0-dev"

android {
    namespace = "co.ke.pharmatrack"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "co.ke.pharmatrack.mobile"
        minSdk = 24
        targetSdk = 36
        versionCode = ptVersionCode
        versionName = ptVersionName
        // Universal APK: Kotlin code is ABI-free; only ML Kit ships .so files.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        // -PptApiUrl=http://localhost:3100 points a debug build at a local server (QA over `adb reverse`).
        buildConfigField("String", "API_URL", "\"${(findProperty("ptApiUrl") as String?) ?: "https://pharmatrack.co.ke"}\"")
    }

    signingConfigs {
        if (keystoreProps != null) {
            create("pharmatrack") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    flavorDimensions += "channel"
    productFlavors {
        // prod = the real app id, installs over the Expo app.
        create("prod") { dimension = "channel" }
        // beta = side by side with the real app on the same phone.
        create("beta") {
            dimension = "channel"
            applicationIdSuffix = ".beta"
            versionNameSuffix = "-beta"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("pharmatrack") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions { isCoreLibraryDesugaringEnabled = true }
    testOptions { unitTests.isReturnDefaultValues = true; unitTests.isIncludeAndroidResources = true }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources.excludes += listOf("/META-INF/{AL2.0,LGPL2.1}", "DebugProbesKt.bin", "kotlin-tooling-metadata.json")
        // Compress the ML Kit .so files in the APK: 11.4 MB → 7.0 MB download
        // (measured Phase 0). Android unpacks them on install.
        jniLibs.useLegacyPackaging = true
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":core:domain"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:data"))
    implementation(project(":core:hardware"))
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.compose.material3.adaptive.navigation.suite)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)
    implementation(libs.mlkit.barcode)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}
