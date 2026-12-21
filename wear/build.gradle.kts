plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Signed with the same key as the phone app (see RELEASING.md).
val signingKeystore: String? = System.getenv("SIGNING_KEYSTORE")

android {
    namespace = "app.pottytrainer.watch"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.pottytrainer.watch"
        // Wear OS 3 (Android 11) and newer.
        minSdk = 30
        targetSdk = 35
        versionCode = System.getenv("VERSION_CODE")?.toIntOrNull() ?: 1
        versionName = "1.0"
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

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

// Privacy: like the phone app, no runtime dependencies beyond the Android
// framework (no Google Play services, no Wear OS libraries).
dependencies {
    testImplementation("junit:junit:4.13.2")
    // Real org.json for parsing tests (Android's copy is stubbed on the JVM). Test-only.
    testImplementation("org.json:json:20240303")
}
