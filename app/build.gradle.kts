plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.pottytrainer"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.pottytrainer"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "2.0"
    }

    buildTypes {
        release {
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
}
