plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("app.cash.paparazzi") // screenshot tests of the settings and keyboard views, no device needed
}

android {
    namespace = "me.itishri.bolkey"
    compileSdk = 35

    defaultConfig {
        applicationId = "me.itishri.bolkey"
        minSdk = 29
        targetSdk = 35
        versionCode = 51
        versionName = "0.7.16"
        ndk { abiFilters += listOf("arm64-v8a") } // high-end phones only
    }

    // Release signing: the key comes from environment variables (GitHub Actions secrets), never
    // from the repository. Without them, a release build is signed with the debug key.
    val keystore = System.getenv("BOLKEY_KEYSTORE")
    signingConfigs {
        if (keystore != null) create("release") {
            storeFile = file(keystore)
            storePassword = System.getenv("BOLKEY_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("BOLKEY_KEY_ALIAS")
            keyPassword = System.getenv("BOLKEY_KEY_PASSWORD")
        }
    }
    buildTypes {
        // Dev builds get their own app ID, name and icon colour (src/debug/res), so they install
        // next to the public release instead of replacing it. Release builds are unchanged.
        debug {
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName(if (keystore != null) "release" else "debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging { jniLibs { useLegacyPackaging = true } }
    // This lint check crashes AGP 8.7 lint on Kotlin 2.2 code (IncompatibleClassChangeError).
    // Bolkey uses no LiveData, so nothing is lost.
    lint { disable += "NullSafeMutableLiveData" }
}

dependencies {
    // sherpa-onnx AAR goes in app/libs/ (see INSTALL.md). Not committed.
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar"))))
    // Clean-up: llama.cpp for Android, from Arm (Apache-2.0; llama.cpp itself is MIT). Its own
    // androidx dependencies need a newer compileSdk and are not used by the parts we call, so
    // they are left out; it needs only kotlinx-coroutines.
    implementation("com.arm:ai-chat:0.1.0") { isTransitive = false }
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303") // real org.json for plain unit tests (android.jar only has stubs)
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}
