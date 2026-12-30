plugins {
    id("com.android.application")
}

// Shown in the app, so it is clear which GitHub build is installed.
val buildNumber = providers.environmentVariable("GITHUB_RUN_NUMBER").getOrElse("local")

android {
    namespace = "com.bnt.heypause"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "com.bnt.heypause"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"

        ndk {
            // Real phones only. Emulator versions would add over 40 MB.
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    signingConfigs {
        getByName("debug") {
            // Public test key, so each test build can update the last one.
            // The Play Store key must never be in this repository.
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        getByName("debug") {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug.$buildNumber"
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // Brings in ONNX Runtime 1.22.0. Do not move ONNX Runtime to 1.29.0 or
    // later: those versions add the INTERNET permission and telemetry.
    implementation("com.github.gkonovalov.android-vad:silero:2.0.10")

    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("com.google.android.material:material:1.14.0")

    testImplementation("junit:junit:4.13.2")
}
