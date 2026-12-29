plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.vails.pkg.editor"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.vails.pkg.editor"
        minSdk = 24
        targetSdk = 35
        versionCode = 140
        versionName = "1.5.23"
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
    implementation(project(":features:editor"))
}
