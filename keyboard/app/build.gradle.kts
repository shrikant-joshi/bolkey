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
        versionCode = 38
        versionName = "0.7.4"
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
    kotlinOptions { jvmTarget = "17" }
    packaging { jniLibs { useLegacyPackaging = true } }
}

dependencies {
    // sherpa-onnx AAR goes in app/libs/ (see INSTALL.md). Not committed.
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar"))))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303") // real org.json for plain unit tests (android.jar only has stubs)
}
