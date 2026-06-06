plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.chaquopy)
}

android {
    namespace = "sg.act.hawkeye"
    compileSdk = 36

    defaultConfig {
        applicationId = "sg.act.hawkeye"
        minSdk = 26
        targetSdk = 36
        versionCode = 10
        versionName = "0.0.10-alpha"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }

    }

    signingConfigs {
        create("release") {
            // Populated by CI via environment variables.
            // Locally: set these in ~/.gradle/gradle.properties or leave unset (APK won't be signed).
            val ksPath  = System.getenv("KEYSTORE_PATH")
            val ksPass  = System.getenv("KEYSTORE_PASSWORD")
            val kAlias  = System.getenv("KEY_ALIAS")
            val kPass   = System.getenv("KEY_PASSWORD")
            if (ksPath != null && ksPass != null && kAlias != null && kPass != null) {
                storeFile     = file(ksPath)
                storePassword = ksPass
                keyAlias      = kAlias
                keyPassword   = kPass
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isDebuggable = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        jniLibs {
            pickFirsts += listOf(
                "**/libc++_shared.so",
                "**/libtflite.so",
                "**/liblitert_lm.so",
                "**/libLiteRt.so",          // litert 2.x and litertlm both ship this
                "**/libLiteRtGpu.so"
            )
        }
    }

    androidResources {
        noCompress += listOf("tflite", "bin", "task", "litertlm")
    }
}

chaquopy {
    defaultConfig {
        version = "3.11"          // pin embedded Python; buildPython must match
        buildPython("python3")    // resolves to python3.11 on the build machine
        pip {
            install("numpy")
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.activity.compose)
    implementation(libs.kotlinx.coroutines.android)

    // Compose
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons)
    implementation(libs.androidx.savedstate.ktx)
    debugImplementation(libs.androidx.ui.tooling)

    // On-device AI — LiteRT 2.x (custom NN + IntentClassifier)
    // litert-gpu 1.4.2 transitively pulls litert-api 1.4.2 which duplicates classes in litert 2.x
    implementation(libs.litert)
    implementation(libs.litert.gpu) {
        exclude(group = "com.google.ai.edge.litert", module = "litert-api")
    }

    // On-device AI — LiteRT-LM (Gemma 4, invoked selectively)
    implementation(libs.litertlm.android)

    // MediaPipe Vision (screen object detection)
    implementation(libs.mediapipe.tasks.vision)

    // ML Kit — on-device OCR (text recognition, no training needed)
    implementation(libs.mlkit.text.recognition)
    // ML Kit — on-device object detection (UI elements, no training needed)
    implementation(libs.mlkit.od)
}
