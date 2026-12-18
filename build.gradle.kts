plugins {
    id("com.android.application") version "8.5.2" apply false
    id("com.android.library") version "8.5.2" apply false
    id("org.jetbrains.kotlin.android") version "1.9.24" apply false
}

// Memastikan release/manifest.json sinkron dengan versi di gradle.properties
// dan semua sha256 berformat valid (64 hex). Jalankan: ./gradlew checkReleaseManifest
tasks.register("checkReleaseManifest") {
    group = "verification"
    description = "Validasi release/manifest.json terhadap VAILS_VERSION_NAME / VAILS_VERSION_CODE."
    doLast {
        val vName = project.property("VAILS_VERSION_NAME").toString()
        val vCode = project.property("VAILS_VERSION_CODE").toString().toInt()
        val manifest = groovy.json.JsonSlurper().parse(file("release/manifest.json")) as Map<*, *>
        val release = manifest["release"] as Map<*, *>
        check(release["versionName"] == vName) {
            "manifest.release.versionName (${release["versionName"]}) != $vName"
        }
        check((release["versionCode"] as Number).toInt() == vCode) {
            "manifest.release.versionCode (${release["versionCode"]}) != $vCode"
        }
        val hex = Regex("[0-9a-fA-F]{64}")
        (manifest["packages"] as List<*>).forEach { entry ->
            val p = entry as Map<*, *>
            check(hex.matches(p["sha256"].toString())) { "sha256 tidak valid untuk paket ${p["id"]}" }
        }
        println("manifest.json OK (versi $vName / build $vCode)")
    }
}
