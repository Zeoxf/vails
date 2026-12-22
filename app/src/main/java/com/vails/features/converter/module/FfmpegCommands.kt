package com.vails.features.converter.module

import com.vails.contract.ConversionPreset

/** Penyusun argumen FFmpeg (murni, tanpa Android). Keluaran selalu ke berkas .part, jadi muxer ditulis eksplisit. */
object FfmpegCommands {
    private val MUXER = mapOf(
        "mp4" to "mp4", "m4a" to "mp4", "mov" to "mov", "mkv" to "matroska", "webm" to "webm",
        "mp3" to "mp3", "ogg" to "ogg", "opus" to "opus", "wav" to "wav", "flac" to "flac", "aac" to "adts", "gif" to "gif", "jpg" to "image2",
    )
    private val AUDIO_ONLY = setOf("m4a", "mp3", "ogg", "opus", "wav", "flac", "aac")

    fun muxerFor(ext: String): String = MUXER[ext.lowercase()] ?: throw IllegalArgumentException("Format $ext tidak dikenal FFmpeg Vails")

    fun build(
        preset: ConversionPreset, input: String, output: String,
        clipInMs: Long? = null, clipOutMs: Long? = null, stripMetadata: Boolean = true,
    ): List<String> {
        val ext = preset.targetExt.lowercase()
        val a = ArrayList<String>()
        a += listOf("-nostdin", "-y", "-hide_banner", "-progress", "pipe:1", "-nostats")
        if (clipInMs != null) a += listOf("-ss", seconds(clipInMs))
        a += listOf("-i", input)
        if (clipInMs != null && clipOutMs != null) a += listOf("-t", seconds(clipOutMs - clipInMs))
        else if (clipOutMs != null) a += listOf("-to", seconds(clipOutMs))
        if (stripMetadata) a += listOf("-map_metadata", "-1", "-map_chapters", "-1")

        val p = preset.params
        val kbps = p["bitrateKbps"]?.toIntOrNull()
        if (ext in AUDIO_ONLY) {
            a += "-vn"
            a += when (ext) {
                "mp3" -> listOf("-c:a", "libmp3lame", "-b:a", "${kbps ?: 192}k")
                "ogg" -> listOf("-c:a", "libvorbis", "-b:a", "${kbps ?: 160}k")
                "opus" -> listOf("-c:a", "libopus", "-b:a", "${kbps ?: 128}k")
                "flac" -> listOf("-c:a", "flac")
                "wav" -> listOf("-c:a", "pcm_s16le")
                else -> listOf("-c:a", "aac", "-b:a", "${kbps ?: 128}k")
            }
            p["sampleRate"]?.toIntOrNull()?.let { a += listOf("-ar", it.toString()) }
            p["loudnorm"]?.takeIf { it == "true" }?.let { a += listOf("-af", "loudnorm=I=-16:TP=-1.5:LRA=11") }
        } else if (ext == "jpg") {
            // Frame strip: satu frame tiap 2 detik, kisi 3x3 (18 detik pertama sejak titik trim).
            a += listOf("-an", "-vf", "fps=1/2,scale=320:-2,tile=3x3", "-frames:v", "1", "-update", "1")
        } else if (ext == "gif") {
            a += listOf("-an", "-vf", "fps=10,scale='min(480,iw)':-2", "-loop", "0")
        } else {
            val reencode = p.containsKey("crf") || p.containsKey("maxHeight") || p.containsKey("fps") || p.containsKey("videoKbps") || ext == "webm"
            if (!reencode) a += listOf("-c", "copy") // remux murni: cepat dan tanpa kehilangan kualitas
            else {
                val vf = ArrayList<String>()
                p["maxHeight"]?.toIntOrNull()?.let { vf += "scale=-2:'min($it,ih)'" }
                p["fps"]?.toIntOrNull()?.let { vf += "fps=$it" }
                if (vf.isNotEmpty()) a += listOf("-vf", vf.joinToString(","))
                val crf = p["crf"]?.toIntOrNull() ?: 26
                if (ext == "webm") a += listOf("-c:v", "libvpx-vp9", "-crf", (crf + 4).toString(), "-b:v", p["videoKbps"]?.let { "${it}k" } ?: "0", "-c:a", "libopus")
                else a += listOf("-c:v", "h264_mediacodec", "-b:v", p["videoKbps"]?.let { "${it}k" } ?: if ((p["maxHeight"]?.toIntOrNull() ?: 1080) <= 720) "2500k" else "5M", "-pix_fmt", "yuv420p", "-movflags", "+faststart", "-c:a", "aac", "-b:a", "${kbps ?: 128}k")
            }
        }
        a += listOf("-f", muxerFor(ext), output)
        return a
    }

    private fun seconds(ms: Long) = "%d.%03d".format(ms / 1000, ms % 1000)
}
