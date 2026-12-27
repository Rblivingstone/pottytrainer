plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Release signing: CI provides these (see RELEASING.md). Without them the
// release APK is built unsigned, which is fine for local builds.
val signingKeystore: String? = System.getenv("SIGNING_KEYSTORE")

android {
    namespace = "app.pottytrainer"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.pottytrainer"
        minSdk = 26
        targetSdk = 35
        // CI sets VERSION_CODE so every published build is an upgrade over the last.
        versionCode = System.getenv("VERSION_CODE")?.toIntOrNull() ?: 3
        versionName = "2.3"
    }

    signingConfigs {
        if (signingKeystore != null) {
            create("release") {
                storeFile = file(signingKeystore)
                storePassword = System.getenv("SIGNING_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("SIGNING_KEY_ALIAS") ?: "pottytrainer"
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD") ?: System.getenv("SIGNING_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            if (signingKeystore != null) signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    // Do not embed Google Play dependency metadata in the APK.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

// Privacy: the app intentionally has NO runtime dependencies beyond the Kotlin
// standard library and the Android framework itself.
dependencies {
    testImplementation("junit:junit:4.13.2")
    // The real org.json for unit tests (Android's copy is only stubs off-device). Not shipped in the APK.
    testImplementation("org.json:json:20240303")
}
