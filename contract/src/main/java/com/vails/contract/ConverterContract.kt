package com.vails.contract

import android.net.Uri
import java.security.MessageDigest
import java.util.Locale

/** Kesiapan jalur konversi untuk satu format tujuan. */
enum class ConverterCapability(val label: String) {
    NATIVE_READY("Siap (bawaan)"),
    FFMPEG_READY("Siap (FFmpeg)"),
    BRIDGE_ONLY("Hanya via Bridge"),
    NEEDS_MODULE("Perlu modul"),
}

enum class ConversionMode { QUICK, STUDIO, BATCH }

enum class MediaGroup { PHOTO, VIDEO, AUDIO, TEXT, ARCHIVE, UNKNOWN }

/** Satu preset. [params] memuat opsi bebas (bitrate, resolusi, kualitas, dst.) sebagai String. */
data class ConversionPreset(
    val id: String,
    val label: String,
    val mode: ConversionMode,
    val group: MediaGroup,
    val targetExt: String,
    val params: Map<String, String> = emptyMap(),
) {
    companion object {
        // Preset Quick sesuai rancangan.
        val SOCIAL_MP4 = ConversionPreset("social_mp4", "Social MP4", ConversionMode.QUICK, MediaGroup.VIDEO, "mp4",
            mapOf("maxHeight" to "1080", "crf" to "26"))
        val AUDIO_ONLY = ConversionPreset("audio_only", "Audio Only", ConversionMode.QUICK, MediaGroup.AUDIO, "m4a",
            mapOf("bitrateKbps" to "128"))
        val LIGHT_WEBP = ConversionPreset("light_webp", "Light WebP", ConversionMode.QUICK, MediaGroup.PHOTO, "webp",
            mapOf("quality" to "80", "stripMetadata" to "true"))
        val BUNDLE_ZIP = ConversionPreset("bundle_zip", "Bundle ZIP", ConversionMode.QUICK, MediaGroup.ARCHIVE, "zip")
        val QUICK: List<ConversionPreset> = listOf(SOCIAL_MP4, AUDIO_ONLY, LIGHT_WEBP, BUNDLE_ZIP)
    }
}

/** Satu masukan. [assetId] terisi bila berasal dari Album/Library Vails. */
data class ConversionInput(
    val uri: Uri,
    val displayName: String,
    val assetId: String? = null,
)

/** Permintaan konversi. Klip dari Viewer dibawa lewat [clipInMs]/[clipOutMs] agar catatan bisa di-backlink. */
data class ConversionRequest(
    val inputs: List<ConversionInput>,
    val preset: ConversionPreset,
    val clipInMs: Long? = null,
    val clipOutMs: Long? = null,
    val bakeRedaction: Boolean = false,
    val stripMetadata: Boolean = true,
    val fromModule: String = ModuleId.VIEWER.id,
) {
    init {
        require(inputs.isNotEmpty()) { "Masukan konversi kosong" }
        if (clipInMs != null && clipOutMs != null) {
            require(clipInMs in 0 until clipOutMs) { "Klip tidak valid: in=$clipInMs out=$clipOutMs" }
        }
    }

    fun toParams(): Map<String, String> = buildMap {
        put(ModuleParams.FROM_MODULE, fromModule)
        put(ConverterParams.PRESET_ID, preset.id)
        put(ConverterParams.MODE, preset.mode.name)
        put(ConverterParams.BAKE_REDACTION, bakeRedaction.toString())
        put(ConverterParams.STRIP_METADATA, stripMetadata.toString())
        inputs.mapNotNull { it.assetId }.takeIf { it.isNotEmpty() }
            ?.let { put(ConverterParams.ASSET_IDS, it.joinToString(",")) }
        clipInMs?.let { put(ConverterParams.CLIP_IN_MS, it.toString()) }
        clipOutMs?.let { put(ConverterParams.CLIP_OUT_MS, it.toString()) }
    }
}

object ConverterParams {
    const val PRESET_ID = "presetId"
    const val MODE = "converterMode"
    const val ASSET_IDS = "assetIds"
    const val CLIP_IN_MS = "clipInMs"
    const val CLIP_OUT_MS = "clipOutMs"
    const val BAKE_REDACTION = "bakeRedaction"
    const val STRIP_METADATA = "stripMetadata"
}

/** Hasil konversi. Konflik duplikat ditangani UI sebelum commit. */
sealed class ConversionResult {
    data class Success(val outputUris: List<Uri>, val dedupKey: String, val logLines: List<String> = emptyList(), val assetId: String? = null, val indexPending: Boolean = false) : ConversionResult()
    data class Duplicate(val existingAssetId: String, val dedupKey: String) : ConversionResult()
    data class NeedsModule(val capability: ConverterCapability, val hint: String) : ConversionResult()
    data class Failed(val reason: String, val retryable: Boolean = false) : ConversionResult()
    object Cancelled : ConversionResult()
}

/** Pilihan pengguna saat hasil sama dengan berkas yang sudah ada. */
enum class DuplicateChoice(val label: String) {
    REUSE_EXISTING("Reuse Existing"),
    SAVE_AS_COPY("Save As Copy"),
    ATTACH_NOTE("Attach Note"),
}

/** Helper murni (tanpa Android) untuk nama berkas, metadata sensitif, dan kunci dedup. */
object ConverterRules {
    private val ILLEGAL = Regex("""[\\/:*?"<>|\u0000-\u001F]""")
    private val SENSITIVE_KEYS = setOf(
        "location", "gps", "gpslatitude", "gpslongitude", "author", "artist", "comment",
        "description", "software", "serial", "make", "model", "sourceurl", "handle",
    )

    /** Nama aman: tanpa path/karakter terlarang/titik di ujung, maksimal [maxLen] termasuk ekstensi. */
    fun sanitizeFileName(raw: String, fallback: String = "vails", maxLen: Int = 120): String {
        val name = raw.substringAfterLast('/').substringAfterLast('\\')
        val dot = name.lastIndexOf('.')
        var base = if (dot > 0) name.substring(0, dot) else name
        var ext = if (dot > 0) name.substring(dot + 1) else ""
        base = ILLEGAL.replace(base, "_").trim().trim('.')
        ext = ILLEGAL.replace(ext, "").lowercase(Locale.ROOT).take(8)
        if (base.isEmpty()) base = fallback
        val room = (maxLen - (if (ext.isEmpty()) 0 else ext.length + 1)).coerceAtLeast(1)
        return if (ext.isEmpty()) base.take(room) else base.take(room) + "." + ext
    }

    /** Buang metadata sensitif dari peta metadata (kunci dibandingkan tanpa huruf besar/kecil). */
    fun redactMetadata(meta: Map<String, String>): Map<String, String> = meta.filterKeys { key ->
        key.lowercase(Locale.ROOT).replace("_", "").replace("-", "") !in SENSITIVE_KEYS
    }.mapValues { Redactor.text(it.value) }

    /** Kunci dedup: isi sumber + preset + opsi (urut stabil), jadi hasil identik → kunci identik. */
    fun dedupKey(
        sourceSha256: String, preset: ConversionPreset, clipInMs: Long? = null, clipOutMs: Long? = null,
        stripMetadata: Boolean = true,
    ): String {
        val canonical = buildString {
            append(sourceSha256.lowercase(Locale.ROOT)).append('|')
            append(preset.id).append('|').append(preset.targetExt).append('|')
            preset.params.toSortedMap().forEach { (k, v) -> append(k).append('=').append(v).append(';') }
            append(clipInMs ?: -1).append('|').append(clipOutMs ?: -1)
            // Hanya ditambahkan bila metadata disimpan, agar kunci lama tetap sama.
            if (!stripMetadata) append("|meta")
        }
        return MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }
}
