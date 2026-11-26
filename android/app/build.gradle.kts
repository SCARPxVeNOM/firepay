import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.google.services)
}

// App Check debug secret for emulators and dev phones: kept in gitignored local.properties
// (or the APP_CHECK_DEBUG_TOKEN env var in CI), never in source.
val localProperties = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val appCheckDebugToken: String =
    localProperties.getProperty("APP_CHECK_DEBUG_TOKEN") ?: System.getenv("APP_CHECK_DEBUG_TOKEN") ?: ""

android {
    namespace = "com.firepay.app"
    compileSdk {
        // Compose 1.13 needs the 37.1+ platform.
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.firepay.app"
        // firebase-ai-ondevice (ML Kit Prompt API / Gemini Nano) needs API 26+.
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            // The debug provider reads this string; it is generated into build/ and ignored in release builds.
            // Without it the provider makes up a token on first run and logs it for registration.
            if (appCheckDebugToken.isNotEmpty()) resValue("string", "firebase_app_check_debug_token", appCheckDebugToken)
        }
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        resValues = true
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.serialization.json)
    implementation(libs.coroutines.play.services)

    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.ai)
    // Not in the BoM yet: Gemini Nano through ML Kit's Prompt API, for hybrid inference.
    implementation(libs.firebase.ai.ondevice)
    ksp(libs.firebase.ai.ksp)
    implementation(libs.firebase.auth)
    implementation(libs.firebase.firestore)
    implementation(libs.firebase.config)
    implementation(libs.firebase.appcheck.playintegrity)
    debugImplementation(libs.firebase.appcheck.debug)

    implementation(libs.code.scanner)
    implementation(libs.zxing.core)

    testImplementation(libs.junit)
}
