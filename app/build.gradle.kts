plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.voiceassist.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.voiceassist.app"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "0.1"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        viewBinding = true
        // Generates BuildConfig.DEBUG, used to gate the dev sign-in
        // bypass in SignInActivity so it only exists in debug builds —
        // never compiled into what gets published to Play. AGP 8+
        // requires opting into this explicitly; it used to be on by
        // default.
        buildConfig = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.3")

    // For the network call to the AI backend
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.json:json:20240303")

    // CameraX, used only by the premium "what am I looking at?" feature
    implementation("androidx.camera:camera-core:1.3.4")
    implementation("androidx.camera:camera-camera2:1.3.4")
    implementation("androidx.camera:camera-lifecycle:1.3.4")
    implementation("androidx.camera:camera-view:1.3.4")

    // Real on-device wake-word engine for "Hey Tailor": openWakeWord
    // (Kotlin/ONNX Runtime port), replacing Porcupine. No vendor account
    // or access key — models are trained offline and shipped as .onnx
    // assets. See WakeWordPrefs.kt and TailorWakeService.kt.
    implementation("xyz.rementia:openwakeword:0.1.5")
    // Pulled in transitively by the library, but declared explicitly
    // since TailorWakeService uses coroutines directly to collect the
    // engine's detection Flow.
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Real subscription billing for Tailor
    implementation("com.android.billingclient:billing-ktx:7.1.1")

    // EncryptedSharedPreferences for the account session (phone + auth
    // token) — this is credential-adjacent data, so it shouldn't sit in
    // plain SharedPreferences the way UI toggles like speech rate do.
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
}
