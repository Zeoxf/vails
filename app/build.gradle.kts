plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.vails.core"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.vails.core"
        minSdk = 24
        targetSdk = 34
        versionCode = 27
        versionName = "1.1.15"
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
}

dependencies {
    // Hanya untuk FileProvider. Tidak ada dependensi berat (FFmpegKit dll.) di tahap ini.
    implementation("androidx.core:core-ktx:1.13.1")
}
