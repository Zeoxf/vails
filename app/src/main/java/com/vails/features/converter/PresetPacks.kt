package com.vails.features.converter

import com.vails.contract.ConversionMode
import com.vails.contract.ConversionPreset
import com.vails.contract.MediaGroup
import com.vails.contract.PackageTypes
import org.json.JSONObject
import java.io.File

/**
 * Preset dari packs/<id>/presets.json:
 * {"schemaVersion":1,"presets":[{"id","label","group","targetExt","params":{}}]}
 */
object PresetPacks {
    private val ID = Regex("^[a-z0-9][a-z0-9_-]{0,47}$")
    private val TARGETS = mapOf(
        MediaGroup.VIDEO to setOf("mp4", "webm", "gif", "mp3", "m4a", "jpg"),
        MediaGroup.AUDIO to setOf("mp3", "m4a", "aac", "ogg", "opus", "wav", "flac"),
        MediaGroup.PHOTO to setOf("jpg", "jpeg", "png", "webp"),
    )
    private val NUMBERS = setOf("maxHeight", "videoKbps", "bitrateKbps", "fps", "crf", "quality", "maxEdge")
    private val FLAGS = setOf("loudnorm", "stripMetadata")

    /** @throws Exception bila ada satu saja preset tidak valid. */
    fun parse(dir: File, packId: String): List<ConversionPreset> {
        val file = File(dir, "presets.json")
        require(file.isFile && file.length() <= 64 * 1024) { "presets.json hilang atau > 64 KB" }
        val root = JSONObject(file.readText())
        require(root.optInt("schemaVersion") == 1) { "schemaVersion harus 1" }
        val arr = root.getJSONArray("presets")
        require(arr.length() in 1..20) { "jumlah preset harus 1..20" }
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val id = o.getString("id")
            require(ID.matches(id)) { "id preset tidak valid" }
            val group = MediaGroup.values().firstOrNull { it.name == o.getString("group") }
            val ext = o.getString("targetExt").lowercase()
            require(group != null && TARGETS[group]?.contains(ext) == true) { "group/targetExt tidak didukung: $id" }
            val raw = o.optJSONObject("params") ?: JSONObject()
            val params = raw.keys().asSequence().toList().associateWith { key ->
                val v = raw.get(key).toString()
                require((key in NUMBERS && v.toIntOrNull() in 1..100_000) || (key in FLAGS && (v == "true" || v == "false"))) {
                    "parameter tidak diizinkan: $key"
                }
                v
            }
            ConversionPreset("pack.$packId.$id", o.getString("label").take(40), ConversionMode.QUICK, group, ext, params)
        }
    }

    /** Preset semua paket CONVERTER_PRESET terpasang; paket rusak dilewati. */
    fun load(packsDir: File): List<ConversionPreset> =
        packsDir.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") }.sortedBy { it.name }.flatMap { dir ->
            runCatching {
                val type = JSONObject(File(dir, PackageTypes.MARKER).readText()).getString("packageType")
                if (type == PackageTypes.CONVERTER_PRESET) parse(dir, dir.name) else emptyList()
            }.getOrDefault(emptyList())
        }
}
