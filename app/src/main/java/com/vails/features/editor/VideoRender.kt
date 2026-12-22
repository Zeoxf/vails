package com.vails.features.editor

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.vails.contract.*
import org.json.JSONArray
import java.io.File
import java.util.Locale

/** Render video: warna, LUT, crop, putar, overlay (pojok kanan bawah) dan musik. */
object VideoRender {
    private fun n(v: Number) = String.format(Locale.US, "%.3f", v.toDouble())

    private const val MAX_SEGMENTS = 120

    /** Kurva exposure sebagai potongan konstan (waktu relatif terhadap awal trim): [mulai, akhir, nilai]. */
    fun exposureSegments(state: EditState, lengthMs: Long): List<Triple<Long, Long, Float>> {
        var quantum = .01f
        while (true) {
            val out = ArrayList<Triple<Long, Long, Float>>()
            var t = 0L
            while (t < lengthMs) {
                val end = minOf(t + 100, lengthMs)
                val v = Math.round(state.exposureAt(state.inMs + (t + end) / 2) / quantum) * quantum
                val last = out.lastOrNull()
                if (last != null && last.third == v) out[out.size - 1] = Triple(last.first, end, v) else out.add(Triple(t, end, v))
                t = end
            }
            if (out.size <= MAX_SEGMENTS) return out
            quantum *= 2
        }
    }

    private fun offsets(m: FloatArray) =
        "lutrgb=" + listOf("r", "g", "b").mapIndexed { i, c -> "$c='clip(val+(${n(m[i * 5 + 4])}),0,255)'" }.joinToString(":")

    fun videoFilter(state: EditState, lut: String?, maxHeight: Int = 0, lengthMs: Long = 0): String {
        // Negatif diterapkan setelah matriks, karena mixer memotong nilai minus.
        val base = if (state.filter == "invert") state.copy(filter = "none") else state
        val m = base.matrix(state.inMs)
        val out = ArrayList<String>()
        when (state.rotation) {
            90 -> out.add("transpose=1")
            180 -> out.add("hflip,vflip")
            270 -> out.add("transpose=2")
        }
        val ratio = state.crop.split(":").mapNotNull { it.toIntOrNull() }
        if (ratio.size == 2) out.add("crop='min(iw,ih*${ratio[0]}/${ratio[1]})':'min(ih,iw*${ratio[1]}/${ratio[0]})'")
        out.add("format=rgb24")
        val names = listOf("r", "g", "b")
        out.add("colorchannelmixer=" + (0..8).joinToString(":") { names[it / 3] + names[it % 3] + "=" + n(m[it / 3 * 5 + it % 3].coerceIn(-2f, 2f)) })
        if (state.exposureKeys.isEmpty() || lengthMs <= 0) out.add(offsets(m))
        else {
            // Satu lutrgb per potongan, diaktifkan lewat timeline FFmpeg.
            val parts = exposureSegments(state, lengthMs)
            parts.forEachIndexed { i, (from, to, value) ->
                val flat = base.copy(exposureKeys = emptyList(), exposure = value)
                val until = if (i == parts.lastIndex) "" else "*lt(t,${n(to / 1000.0)})"
                out.add(offsets(flat.matrix()) + ":enable='gte(t,${n(from / 1000.0)})$until'")
            }
        }
        if (state.filter == "invert") out.add("negate")
        if (lut != null) out.add("lut3d=file=$lut")
        if (state.vignette) out.add("vignette")
        if (maxHeight > 0) out.add("scale=-2:'min($maxHeight,ih)'")
        out.add("crop=trunc(iw/2)*2:trunc(ih/2)*2")
        return out.joinToString(",")
    }

    fun args(state: EditState, input: String, output: String, overlay: String?, music: String?,
             lut: String?, hasAudio: Boolean, durationMs: Long,
             profile: ExportProfile = ExportProfiles.DEFAULT): List<String> {
        val end = if (state.outMs > 0) state.outMs else durationMs
        require(end > state.inMs) { "rentang trim kosong" }
        val a = mutableListOf("-y", "-ss", n(state.inMs / 1000.0), "-t", n((end - state.inMs) / 1000.0), "-i", input)
        var graph = "[0:v]" + videoFilter(state, lut, profile.videoHeight, end - state.inMs)
        var next = 1
        graph += if (overlay != null) {
            a.addAll(listOf("-i", overlay))
            "[base];[${next++}:v]scale=360:-2,format=rgba,colorchannelmixer=aa=${n(state.opacity)}[top];[base][top]overlay=W-w-16:H-h-16[v]"
        } else "[v]"
        var audio = if (hasAudio) "0:a" else null
        if (music != null) {
            a.addAll(listOf("-i", music))
            val delay = (state.track2OffsetMs - state.inMs).coerceAtLeast(0)
            val chain = ";[$next:a]volume=${n(state.track2Volume)},adelay=delays=$delay:all=1"
            graph += if (hasAudio) "$chain[m];[0:a][m]amix=inputs=2:duration=first[a]" else "$chain,apad[a]"
            audio = "[a]"
        }
        a.addAll(listOf("-filter_complex", graph, "-map", "[v]"))
        audio?.let { a.addAll(listOf("-map", it, "-c:a", "aac", "-b:a", "128k")) }
        a.addAll(listOf("-c:v", "h264_mediacodec", "-b:v", profile.videoBitrate, "-pix_fmt", "yuv420p", "-shortest", "-movflags", "+faststart", output))
        return a
    }

    /** Sinkron; panggil di luar main thread. */
    fun render(context: Context, uri: Uri, state: EditState, durationMs: Long, engine: EditorEngine, sink: AssetSink,
               profile: ExportProfile = ExportProfiles.DEFAULT): MediaAsset {
        val dir = File(context.cacheDir, "editor-render").apply { deleteRecursively(); mkdirs() }
        try {
            fun local(source: String, name: String) = if (source.isEmpty()) null else File(dir, name).also { file ->
                context.contentResolver.openInputStream(Uri.parse(source))!!.use { i -> file.outputStream().use { i.copyTo(it) } }
            }.absolutePath
            val retriever = MediaMetadataRetriever()
            val (video, audio) = try {
                retriever.setDataSource(context, uri)
                (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) != null) to
                    (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) != null)
            } finally {
                retriever.release()
            }
            require(video) { "media ini bukan video" }
            val out = File(dir, "out.mp4")
            val args = args(state, local(uri.toString(), "in")!!, out.absolutePath, local(state.overlay, "top"),
                local(state.track2, "music"), local(state.lut, "look.cube"), audio, durationMs, profile)
            val result = ModuleRouter(context).route(ModuleId.CONVERTER,
                ModulePayload(ModuleActions.EDITOR_RENDER, params = mapOf("args" to JSONArray(args).toString())))
            if (result !is ModuleResult.Success) error((result as? ModuleResult.Failure)?.reason ?: "Modul Converter tidak tersedia")
            return engine.commit(out, VailsFiles.convertedDir(context), "render.mp4", "video/mp4", sink)
        } finally {
            dir.deleteRecursively()
        }
    }
}
