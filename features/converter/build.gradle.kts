plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.vails.features.converter"
    compileSdk = 35
    defaultConfig { minSdk = 24 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    // Hanya kelas Java; pustaka native dipasang saat aplikasi berjalan.
    compileOnly(files("libs/ffmpeg-kit-6.1.1-classes.jar"))
    testImplementation(files("libs/ffmpeg-kit-6.1.1-classes.jar"))
    compileOnly("com.arthenica:smart-exception-java:0.2.1")
    implementation(project(":contract"))
    implementation(project(":core"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
