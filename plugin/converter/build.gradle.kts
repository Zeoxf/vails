plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.vails.pkg.converter"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.vails.pkg.converter"
        minSdk = 24
        targetSdk = 35
        versionCode = 133
        versionName = "1.5.16"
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
    implementation(project(":features:converter"))
}
