package com.vails.contract

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object PackageTypes {
    const val THEME_PACK = "THEME_PACK"
    const val PROVIDER_BUNDLE = "PROVIDER_BUNDLE"
    const val CONVERTER_PRESET = "CONVERTER_PRESET"
    const val EDITOR_PRESET = "EDITOR_PRESET"
    const val ENGINE_MODULE = "ENGINE_MODULE"

    /** Ditulis importer ke packs/<id>; isi bawaan ZIP dengan nama ini selalu dibuang. */
    const val MARKER = ".vails-package.json"
}

/** Metadata paket (dari manifest jarak jauh dan/atau manifest.json di dalam ZIP). */
data class PackageSpec(
    val packageType: String? = null,
    val minAppVersionCode: Long? = null,
    val abis: List<String> = emptyList(),
    val sizeBytes: Long? = null,
) {
    /** null = lolos. */
    fun problem(appVersionCode: Long, deviceAbis: List<String>, actualSize: Long?): String? = when {
        minAppVersionCode != null && appVersionCode < minAppVersionCode ->
            "Butuh Vails versionCode >= $minAppVersionCode (terpasang $appVersionCode)"
        abis.isNotEmpty() && abis.none { it == "universal" || it in deviceAbis } ->
            "ABI paket (${abis.joinToString()}) tidak cocok dengan perangkat"
        sizeBytes != null && actualSize != null && sizeBytes != actualSize ->
            "sizeBytes tidak cocok (manifest $sizeBytes, berkas $actualSize)"
        else -> null
    }

    fun toJson(): JSONObject = JSONObject().also { o ->
        packageType?.let { o.put("packageType", it) }
        minAppVersionCode?.let { o.put("minAppVersionCode", it) }
        if (abis.isNotEmpty()) o.put("abis", JSONArray(abis))
        sizeBytes?.let { o.put("sizeBytes", it) }
    }

    companion object {
        /** Bidang `download.<key>` dengan fallback `<key>` di akar entri. */
        fun download(o: JSONObject, key: String): String {
            val nested = o.optJSONObject("download")?.optString(key, "")?.trim().orEmpty()
            return nested.ifEmpty { o.optString(key, "").trim() }
        }

        /** @throws IllegalArgumentException bila bidang ada tetapi tipenya salah. */
        fun from(o: JSONObject): PackageSpec {
            // Tanpa schemaVersion dianggap 1 agar paket lama tetap bisa dipasang.
            require(!o.has("schemaVersion") || o.optInt("schemaVersion", -1) == 1) {
                "schemaVersion paket tidak didukung"
            }
            fun positive(source: JSONObject?, key: String): Long? {
                if (source == null || !source.has(key) || source.isNull(key)) return null
                val n = source.opt(key) as? Number
                require(n != null && n.toLong() > 0) { "$key harus angka positif" }
                return n.toLong()
            }
            val rawAbi = o.opt("abis") ?: o.opt("abi")
            val abis = when (rawAbi) {
                null, JSONObject.NULL -> emptyList()
                is String -> listOf(rawAbi)
                is JSONArray -> (0 until rawAbi.length()).map {
                    requireNotNull(rawAbi.opt(it) as? String) { "abi harus string" }
                }
                else -> throw IllegalArgumentException("abi harus string atau larik string")
            }.map { it.trim() }.filter { it.isNotEmpty() }
            return PackageSpec(
                packageType = if (o.isNull("packageType")) null else o.optString("packageType").trim().uppercase().ifEmpty { null },
                minAppVersionCode = positive(o, "minAppVersionCode"),
                abis = abis,
                sizeBytes = positive(o.optJSONObject("download"), "sizeBytes") ?: positive(o, "sizeBytes"),
            )
        }
    }
}

sealed class HandlerResult {
    /** [receipt] = id yang dipasang handler, dipakai saat copot/upgrade. */
    data class Ok(val receipt: List<String> = emptyList()) : HandlerResult()
    data class Rejected(val reason: String) : HandlerResult()
}

/** Pemasang isi paket untuk satu packageType. [install] harus atomik: ditolak = tidak mengubah apa pun. */
interface PackageHandler {
    val type: String
    fun install(dir: File, previous: List<String>): HandlerResult
    fun uninstall(receipt: List<String>) {}
    /** Dipanggil setelah paket tercatat; aman untuk membuang sisa versi lama di sini. */
    fun commit(previous: List<String>, receipt: List<String>) {}
}

class PackageDispatcher(handlers: List<PackageHandler> = emptyList()) {
    private val byType = handlers.associateBy { it.type }
    fun handlerFor(type: String): PackageHandler? = byType[type]
}
