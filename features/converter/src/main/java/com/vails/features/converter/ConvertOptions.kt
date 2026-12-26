package com.vails.features.converter

import com.vails.contract.ConversionMode
import com.vails.contract.ConversionPreset
import com.vails.contract.MediaGroup
import com.vails.features.converter.probe.ExecutionTier

/** Pengaturan lanjutan yang benar-benar dipakai engine. */
enum class ConvertSetting { QUALITY, RESOLUTION, FPS, VIDEO_BITRATE, AUDIO_BITRATE, NORMALIZE, RESIZE, FILENAME, METADATA }

/** Pilihan pengguna; nilai yang tidak didukung target diabaikan oleh [apply]. Murni agar bisa diuji. */
data class ConvertOptions(
    val quality: Int = BALANCED,
    /** null = bawaan preset, 0 = ukuran asli. */
    val maxHeight: Int? = null,
    val fps: Int? = null,
    val videoKbps: Int? = null,
    val audioKbps: Int? = null,
    val normalize: Boolean = false,
    val resize: Map<String, String> = emptyMap(),
    val outName: String = "",
    val keepMetadata: Boolean = false,
) {
    fun apply(p: ConversionPreset, group: MediaGroup?, tier: ExecutionTier): ConversionPreset {
        val s = supported(group, p.targetExt, tier)
        val m = HashMap(p.params)
        if (ConvertSetting.QUALITY in s && quality != BALANCED) {
            val light = quality == LIGHT
            if (light) m["maxHeight"] = "720" else m.remove("maxHeight")
            m["crf"] = if (light) "30" else "20"
            m["quality"] = if (light) "60" else "95"
            m["bitrateKbps"] = if (light) "96" else "192"
        }
        if (ConvertSetting.RESOLUTION in s && maxHeight != null) {
            if (maxHeight == 0) m.remove("maxHeight") else m["maxHeight"] = maxHeight.toString()
        }
        if (ConvertSetting.FPS in s) fps?.let { m["fps"] = it.toString() }
        if (ConvertSetting.VIDEO_BITRATE in s) videoKbps?.let { m["videoKbps"] = it.toString() }
        if (ConvertSetting.AUDIO_BITRATE in s) audioKbps?.let {
            m["bitrateKbps"] = it.toString()
            // Tanpa kunci video, FFmpeg hanya menyalin stream dan bitrate audio diabaikan.
            if (group == MediaGroup.VIDEO && p.targetExt in VIDEO_OUT && REENCODE.none(m::containsKey)) m["crf"] = "26"
        }
        if (ConvertSetting.NORMALIZE in s && normalize) m["loudnorm"] = "true"
        if (ConvertSetting.RESIZE in s) m.putAll(resize)
        return p.copy(params = m)
    }

    fun stripMetadata(group: MediaGroup?, ext: String, tier: ExecutionTier) =
        !(keepMetadata && ConvertSetting.METADATA in supported(group, ext, tier))

    companion object {
        const val LIGHT = 0
        const val BALANCED = 1
        const val HIGH = 2
        private val VIDEO_OUT = setOf("mp4", "webm", "mkv", "mov")
        private val LOSSY_AUDIO = setOf("mp3", "m4a", "aac", "ogg", "opus")
        private val LOUD = setOf("mp3", "ogg", "opus")
        private val REENCODE = listOf("crf", "maxHeight", "fps", "videoKbps")

        fun supported(group: MediaGroup?, ext: String, tier: ExecutionTier): Set<ConvertSetting> {
            if (group == null) return emptySet()
            val e = ext.lowercase()
            val av = group == MediaGroup.VIDEO || group == MediaGroup.AUDIO
            val s = linkedSetOf<ConvertSetting>()
            when {
                group == MediaGroup.VIDEO && e in VIDEO_OUT -> s += listOf(
                    ConvertSetting.QUALITY, ConvertSetting.RESOLUTION, ConvertSetting.FPS,
                    ConvertSetting.VIDEO_BITRATE, ConvertSetting.AUDIO_BITRATE,
                )
                av && e in LOSSY_AUDIO -> {
                    s += listOf(ConvertSetting.QUALITY, ConvertSetting.AUDIO_BITRATE)
                    // Worker Termux tidak meneruskan loudnorm.
                    if (e in LOUD && tier != ExecutionTier.BRIDGE) s += ConvertSetting.NORMALIZE
                }
                group == MediaGroup.PHOTO && e in setOf("jpg", "jpeg", "webp") ->
                    s += listOf(ConvertSetting.QUALITY, ConvertSetting.RESIZE)
                group == MediaGroup.PHOTO && e == "png" -> s += ConvertSetting.RESIZE
            }
            s += ConvertSetting.FILENAME
            // Jalur bawaan selalu membuang metadata.
            val external = tier == ExecutionTier.FFMPEG || tier == ExecutionTier.BRIDGE
            if (av && external && e !in setOf("gif", "jpg", "zip")) s += ConvertSetting.METADATA
            return s
        }
    }
}

/** Daftar preset menurut jenis media. */
object PresetCatalog {
    private val AUDIO_EXT = listOf("mp3", "m4a", "aac", "wav", "ogg", "opus", "flac")

    fun forMedia(group: MediaGroup?, sourceExt: String, packs: List<ConversionPreset>): List<ConversionPreset> {
        if (group == null) return ConversionPreset.QUICK
        fun t(id: String, label: String, ext: String, vararg params: Pair<String, String>) =
            ConversionPreset(id, label, ConversionMode.QUICK, group, ext, mapOf(*params))
        val media = when (group) {
            MediaGroup.VIDEO -> listOf(
                ConversionPreset.SOCIAL_MP4,
                t("light_mp4", "Kompres Ringan", "mp4", "maxHeight" to "720", "crf" to "30"),
                ConversionPreset.AUDIO_ONLY.copy(label = "Ekstrak Audio (M4A)"),
                t("video_mp3", "Ekstrak MP3", "mp3", "bitrateKbps" to "192"),
                t("video_webm", "Ubah ke WEBM", "webm"),
                t("video_gif", "Buat GIF", "gif"),
                t("video_frame", "Ambil Frame", "jpg"),
                t("trim_video", "Potong Klip", "mp4"),
            )
            MediaGroup.AUDIO -> listOf(
                t("audio_mp3", "MP3", "mp3"), t("audio_m4a", "AAC / M4A", "m4a"),
                t("audio_ogg", "OGG", "ogg"), t("audio_opus", "OPUS", "opus"),
                t("audio_wav", "WAV", "wav"),
                t("trim_audio", "Potong Audio", sourceExt.lowercase().takeIf { it in AUDIO_EXT } ?: "m4a"),
            )
            MediaGroup.PHOTO -> listOf(
                ConversionPreset.LIGHT_WEBP,
                t("photo_jpg", "JPG Kompres", "jpg", "quality" to "75"),
                t("photo_png", "PNG Lossless", "png"),
                t("photo_resize", "Resize & Strip EXIF", if (sourceExt.equals("png", true)) "png" else "jpg"),
            )
            else -> emptyList()
        }
        val manifest = t("bundle_md_json", "Bundle MD+JSON", "zip", "bundle" to "mdjson")
        return media + packs.filter { it.group == group } + ConversionPreset.BUNDLE_ZIP + manifest
    }
}
