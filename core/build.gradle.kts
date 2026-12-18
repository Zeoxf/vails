plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Keystore rilis dibaca dari keystore.properties (di-.gitignore, TIDAK ikut repo / zip).
val keystoreProps = java.util.Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.vails.core"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.vails.core"
        minSdk = 26
        targetSdk = 34
        versionCode = providers.gradleProperty("VAILS_VERSION_CODE").get().toInt()
        versionName = providers.gradleProperty("VAILS_VERSION_NAME").get()
    }

    signingConfigs {
        if (keystoreProps.isNotEmpty()) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (keystoreProps.isNotEmpty()) {
                signingConfig = signingConfigs.getByName("release")
            }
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
    // Satu-satunya dependensi compile-time ke kode Vails lain:
    implementation(project(":shared-contract"))

    // Modul fitur hanya runtimeOnly: core tidak bisa meng-import kelasnya.
    // Dimuat lewat ModuleCatalog.handlerClass (lihat MonolithRegistry).
    runtimeOnly(project(":features:converter"))
    runtimeOnly(project(":features:editor"))
    runtimeOnly(project(":features:art"))

    implementation("androidx.core:core:1.13.1") // FileProvider

    testImplementation("junit:junit:4.13.2")
}
