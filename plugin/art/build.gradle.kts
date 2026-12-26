plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.vails.pkg.art"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.vails.pkg.art"
        minSdk = 24
        targetSdk = 35
        versionCode = 128
        versionName = "1.5.11"
    }
    buildTypes { release { isMinifyEnabled = false } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(project(":contract"))
    implementation(project(":core"))
    implementation(project(":features:art"))
}
