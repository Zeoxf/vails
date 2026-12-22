package com.vails.contract

import org.json.JSONObject
import java.io.File

data class EditorPreset(
    val label: String, val exposure: Float, val contrast: Float, val saturation: Float,
    val filter: String, val grade: String, val vignette: Boolean, val lut: File?,
)

/** packs/<id>/editor-presets.json: {"schemaVersion":1,"presets":[{"label", ...opsional}]} */
object EditorPresets {
    private val LUT_NAME = Regex("^[A-Za-z0-9_-]{1,48}\\.cube$")

    /** @throws Exception bila ada satu saja preset tidak valid. */
    fun parse(dir: File): List<EditorPreset> {
        val file = File(dir, "editor-presets.json")
        require(file.isFile && file.length() <= 64 * 1024) { "berkas hilang atau > 64 KB" }
        val root = JSONObject(file.readText())
        require(root.optInt("schemaVersion") == 1) { "schemaVersion harus 1" }
        val list = root.getJSONArray("presets")
        exportProfiles(dir)
        require(list.length() in (if (root.has("tiers") || root.has("exportProfiles")) 0 else 1)..20) { "jumlah preset harus 1..20" }
        return List(list.length()) { i ->
            val o = list.getJSONObject(i)
            fun number(key: String, default: Double, min: Double, max: Double): Float {
                val v = if (o.has(key)) o.getDouble(key) else default
                require(v in min..max) { "$key di luar rentang" }
                return v.toFloat()
            }
            fun choice(key: String, allowed: List<String>) =
                o.optString(key, allowed[0]).also { require(it in allowed) { "$key tidak dikenal" } }
            val name = o.optString("lut")
            val lut = if (name.isEmpty()) null else File(dir, name).also {
                require(LUT_NAME.matches(name) && it.isFile && it.length() <= 8 * 1024 * 1024) { "lut tidak valid" }
            }
            EditorPreset(
                o.getString("label").take(32),
                number("exposure", 0.0, -1.0, 1.0), number("contrast", 1.0, 0.0, 3.0), number("saturation", 1.0, 0.0, 3.0),
                choice("filter", listOf("none", "mono", "fade")), choice("grade", listOf("none", "warm", "cool")),
                o.optBoolean("vignette"), lut,
            )
        }
    }

    /**
     * Bidang opsional "exportProfiles": [{"id","label","format":"jpg|png","maxSide","quality","videoMbps","videoHeight"}].
     * @throws Exception bila ada yang tidak valid.
     */
    fun exportProfiles(dir: File): List<ExportProfile> {
        val a = JSONObject(File(dir, "editor-presets.json").readText()).optJSONArray("exportProfiles") ?: return emptyList()
        require(a.length() <= 8) { "maksimal 8 profil ekspor" }
        return List(a.length()) { i ->
            val o = a.getJSONObject(i)
            val id = o.getString("id")
            require(Regex("^[A-Za-z0-9_-]{1,32}$").matches(id)) { "id profil tidak valid" }
            val format = o.optString("format", "jpg")
            require(format == "jpg" || format == "png") { "format harus jpg atau png" }
            fun whole(key: String, default: Int, range: IntRange, zero: Boolean = false) =
                o.optInt(key, default).also { require(it in range || zero && it == 0) { "$key di luar rentang" } }
            ExportProfile(
                "${dir.name}/$id", o.getString("label").take(32), if (format == "png") "image/png" else "image/jpeg", format,
                whole("maxSide", 0, 256..4096, true), whole("quality", 90, 40..100),
                "${whole("videoMbps", 5, 1..20)}M", whole("videoHeight", 0, 240..2160, true),
            )
        }
    }

    fun loadExportProfiles(packsDir: File): List<ExportProfile> =
        packs(packsDir).flatMap { runCatching { parse(it); exportProfiles(it) }.getOrDefault(emptyList()) }

    /** Tier yang dibuka paket-paket terpasang (bidang opsional "tiers"). */
    fun tiers(packsDir: File): List<String> = packs(packsDir).flatMap { dir ->
        runCatching {
            parse(dir)
            val a = JSONObject(File(dir, "editor-presets.json").readText()).optJSONArray("tiers")
            List(a?.length() ?: 0) { a!!.getString(it) }
        }.getOrDefault(emptyList())
    }

    private fun packs(packsDir: File) =
        packsDir.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") }.sortedBy { it.name }.filter { dir ->
            runCatching { JSONObject(File(dir, PackageTypes.MARKER).readText()).getString("packageType") == PackageTypes.EDITOR_PRESET }
                .getOrDefault(false)
        }

    /** Preset semua paket EDITOR_PRESET terpasang; paket rusak dilewati. */
    fun load(packsDir: File): List<EditorPreset> =
        packs(packsDir).flatMap { runCatching { parse(it) }.getOrDefault(emptyList()) }
}
