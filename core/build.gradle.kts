plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.vails.core"
    compileSdk = 35

    defaultConfig {
        minSdk = 24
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
    api(project(":contract"))
    // Hanya kelas Java; pustaka native dipasang saat aplikasi berjalan.
    api(files("libs/ffmpeg-kit-6.1.1-classes.jar"))
    api("com.arthenica:smart-exception-java:0.2.1")
    // Hanya untuk FileProvider. Tidak ada dependensi berat (FFmpegKit dll.) di tahap ini.
    api("androidx.core:core-ktx:1.13.1")
    // Preview editor (GPU). 1.4.x cocok dengan Kotlin 1.9.
    api("androidx.media3:media3-exoplayer:1.4.1")
    api("androidx.media3:media3-effect:1.4.1")
    api("androidx.media3:media3-transformer:1.4.1")
    api("androidx.media3:media3-common:1.4.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303") // org.json di android.jar hanya stub untuk unit test
}

// Tampilkan pesan assertion lengkap di konsol (Code on the Go tidak membuka laporan HTML).
tasks.withType<Test>().configureEach {
    testLogging {
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
