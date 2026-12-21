package com.vails.features.converter.module

import org.json.JSONObject

/**
 * `module.json` di akar paket. Contoh:
 * {"id":"ffmpeg","versionCode":3,"engine":"jni","abis":{"arm64-v8a":"lib/arm64-v8a/libvailsffmpeg.so"},
 *  "files":{"lib/arm64-v8a/libvailsffmpeg.so":"<sha256>"}}
 */
data class ModuleManifest(
    val id: String,
    val versionCode: Long,
    val engine: String,
    val abis: Map<String, String>,
    val files: Map<String, String>,
) {
    /** Entri biner untuk ABI pertama perangkat yang didukung paket, atau null. */
    fun entryFor(supportedAbis: List<String>): Pair<String, String>? =
        supportedAbis.firstOrNull { it in abis }?.let { it to abis.getValue(it) }

    companion object {
        const val FILE_NAME = "module.json"

        /** Parse + validasi bentuk. Melempar [IllegalArgumentException] berisi alasan yang bisa ditampilkan. */
        fun parse(text: String): ModuleManifest {
            val o = try { JSONObject(text) } catch (e: Exception) { throw IllegalArgumentException("module.json bukan JSON valid") }
            val id = o.optString("id")
            val version = o.optLong("versionCode", 0)
            val engine = o.optString("engine")
            require(id.isNotEmpty()) { "module.json: id kosong" }
            require(version >= 1) { "module.json: versionCode harus >= 1" }
            require(engine == "jni" || engine == "exec") { "module.json: engine harus jni atau exec" }
            val abis = o.optJSONObject("abis")?.let { j -> j.keys().asSequence().associateWith { j.getString(it) } }.orEmpty()
            val files = o.optJSONObject("files")?.let { j -> j.keys().asSequence().associateWith { j.getString(it).lowercase() } }.orEmpty()
            require(abis.isNotEmpty()) { "module.json: abis kosong" }
            (abis.values + files.keys).forEach {
                require(!it.startsWith("/") && !it.contains("..") && !it.contains('\\')) { "module.json: path tidak aman: $it" }
            }
            abis.values.forEach { require(it in files) { "module.json: $it belum punya checksum di files" } }
            files.values.forEach { require(Regex("^[0-9a-f]{64}$").matches(it)) { "module.json: checksum bukan SHA-256" } }
            return ModuleManifest(id, version, engine, abis, files)
        }
    }
}
