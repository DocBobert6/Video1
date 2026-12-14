plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "app.video1.tv"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.video1.tv"
        minSdk = 31
        targetSdk = 34
        versionCode = 4
        versionName = "0.1.0-alpha.4"
        ndk {
            // Onn 4K Pro userspace is 32-bit; ship v7a plus arm64 for other boxes.
            abiFilters += listOf("armeabi-v7a", "arm64-v8a")
        }
    }

    signingConfigs {
        create("release") {
            val ks = System.getenv("ANDROID_KEYSTORE_PATH")
            if (!ks.isNullOrBlank()) {
                storeFile = file(ks)
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ANDROID_KEY_ALIAS")
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            if (!System.getenv("ANDROID_KEYSTORE_PATH").isNullOrBlank()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        debug { isMinifyEnabled = false }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    testOptions { unitTests { isIncludeAndroidResources = true } }
    packaging { jniLibs { useLegacyPackaging = false } }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.documentfile)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    implementation(libs.media3.common)
    implementation(libs.media3.effect)
    // Explicit: DefaultExtractorsFactory (Matroska/WebM, MP4, TS, FLV,
    // Ogg, AVI, WAV, FLAC, ADTS) must never depend on transitive luck.
    implementation(libs.media3.extractor)
    // Jellyfin FFmpeg audio decoder (GPL-3.0). Latest published artifact is
    // 1.9.0+1 (tracks Media3 1.9.0); Jellyfin's own app pairs it with
    // Media3 1.11.1. Ships armeabi-v7a libffmpegJNI.so (verified 2026-12-14).
    implementation(libs.jellyfin.ffmpeg.decoder)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.foundation)
    implementation(libs.compose.runtime)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
}
