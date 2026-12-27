plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.vails.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.vails.core"
        minSdk = 24
        targetSdk = 35
        versionCode = 133
        versionName = "1.5.16"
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
    implementation(project(":contract"))
    implementation(project(":core"))
    implementation(files("../features/converter/libs/ffmpeg-kit-6.1.1-classes.jar"))
    implementation("com.arthenica:smart-exception-java:0.2.1")
    implementation("androidx.media3:media3-common:1.4.1")
    implementation("androidx.media3:media3-effect:1.4.1")
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-transformer:1.4.1")
    // -Pvails.art=false membangun APK tanpa Art (status: belum terpasang).
    if (providers.gradleProperty("vails.art").orNull != "false") implementation(project(":features:art"))
    if (providers.gradleProperty("vails.converter").orNull != "false") implementation(project(":features:converter"))
    if (providers.gradleProperty("vails.editor").orNull != "false") implementation(project(":features:editor"))
    // Hanya untuk FileProvider. Tidak ada dependensi berat (FFmpegKit dll.) di tahap ini.
    implementation("androidx.core:core-ktx:1.13.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303") // org.json di android.jar hanya stub untuk unit test
}

// Tampilkan pesan assertion lengkap di konsol (Code on the Go tidak membuka laporan HTML).
tasks.withType<Test>().configureEach {
    testLogging {
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
