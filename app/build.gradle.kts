plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// FFmpeg opsional: ikut hanya bila ada AAR di app/libs.
val ffmpegAars = fileTree("libs") { include("*.aar") }
// Alternatif tanpa berkas: -PvailsFfmpeg=<koordinat Maven> atau isi di gradle.properties.
val ffmpegMaven = providers.gradleProperty("vailsFfmpeg").orNull?.takeIf { it.isNotBlank() }
val hasFfmpeg = !ffmpegAars.isEmpty || ffmpegMaven != null

android {
    sourceSets.getByName("main").java.srcDir(if (hasFfmpeg) "src/ffmpeg/java" else "src/noffmpeg/java")
    namespace = "com.vails.core"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.vails.core"
        minSdk = 24
        targetSdk = 34
        versionCode = 46
        versionName = "1.3.0"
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
    if (hasFfmpeg) {
        if (ffmpegAars.isEmpty) implementation(ffmpegMaven!!) else implementation(ffmpegAars)
        implementation("com.arthenica:smart-exception-java:0.2.1") // tidak ikut bila AAR lokal
    }
    // Hanya untuk FileProvider. Tidak ada dependensi berat (FFmpegKit dll.) di tahap ini.
    implementation("androidx.core:core-ktx:1.13.1")
}
