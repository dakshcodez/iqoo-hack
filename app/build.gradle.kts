plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

android {
    namespace = "com.gharparakh"
    compileSdk {
        // Compose 1.13 needs API 37.1+ to compile against; targetSdk stays at 37.
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.gharparakh"
        minSdk = 29
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Final-round 3D room capture (room3d/): on in debug builds, off in release builds so the
        // Round 2 app never shows it (the ARCore libraries still ship). Switch it on in a release build with -Pgharparakh.room3d=true.
        val room3d = (findProperty("gharparakh.room3d") as String?)?.toBoolean() ?: false
        buildConfigField("boolean", "ROOM_3D_RELEASE", room3d.toString())
    }

    buildTypes {
        debug {
            // Phones are arm64; x86_64 is only for the emulator. 32-bit ARM is left out: no team
            // or Final phone needs it, and it halves the native libraries in the APK.
            ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // arm64 only by default. To try a release build on the emulator:
            // ./gradlew assembleRelease -Pgharparakh.abis=x86_64
            val abis = (findProperty("gharparakh.abis") as String?) ?: "arm64-v8a"
            ndk { abiFilters += abis.split(",").map { it.trim() } }
            // Signed with the debug key so the prototype installs on our phones without a release
            // keystore (and updates a debug install in place). The report signing key is separate:
            // it lives in Android Keystore and has nothing to do with the APK signature.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    androidResources {
        // Model files must stay uncompressed so they can be memory-mapped.
        noCompress += listOf("tflite", "traineddata")
    }
}

room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    // Hardware modules. Declared here so module owners do not need to edit this file.
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.compose)
    implementation(libs.androidx.camera.view) // PreviewView, used by VisionInspect
    implementation(libs.androidx.biometric)
    implementation(libs.zxing.core)
    implementation(libs.tesseract4android)
    // Final-round 3D room capture. Optional at runtime: the manifest marks ARCore "optional", so
    // the app installs and runs without it and falls back to typed room sizes.
    implementation(libs.arcore)

    // LiteRT 2.x: the classic CPU Interpreter (org.tensorflow.lite) plus CompiledModel/Accelerator
    // for GPU and NPU. The old org.tensorflow.lite.gpu.GpuDelegate is not in 2.x.
    implementation(libs.litert)
    // VoiceGuide: on-device LLM runtime (Apache-2.0). The model itself is a model pack, not in the APK.
    implementation(libs.litertlm.android)

    // Add when the first geometry code needs it (large, so not bundled until used):
    // implementation(libs.opencv)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.kotlinx.coroutines.test)
}
