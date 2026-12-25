package com.vails.features.editor

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.vails.contract.*
import org.json.JSONArray
import java.io.File
import java.util.Locale

/** Render video: warna, LUT, crop, putar, overlay (sisipan pojok, atau sebingkai bila Blend/Mask) dan musik. */
object VideoRender {
    private fun n(v: Number) = String.format(Locale.US, "%.3f", v.toDouble())

    private const val MAX_SEGMENTS = 120

    /** Berkas klip sambungan yang sudah disalin lokal. */
    data class ClipInput(val path: String, val inMs: Long, val outMs: Long, val hasAudio: Boolean)

    /** Nilai [sample] sebagai potongan konstan (waktu keluaran): [mulai, akhir, nilai]. */
    private fun <T> segments(lengthMs: Long, sample: (Long, Float) -> T): List<Triple<Long, Long, T>> {
        var quantum = .01f
        while (true) {
            val out = ArrayList<Triple<Long, Long, T>>()
            var t = 0L
            while (t < lengthMs) {
                val end = minOf(t + 100, lengthMs)
                val v = sample((t + end) / 2, quantum)
                val last = out.lastOrNull()
                if (last != null && last.third == v) out[out.size - 1] = Triple(last.first, end, v) else out.add(Triple(t, end, v))
                t = end
            }
            if (out.size <= MAX_SEGMENTS) return out
            quantum *= 2
        }
    }

    private fun quantize(v: Float, q: Float) = Math.round(v / q) * q

    fun exposureSegments(state: EditState, lengthMs: Long) =
        segments(lengthMs) { t, q -> quantize(state.exposureAt(state.inMs + t), q) }

    private fun mixer(m: FloatArray): String {
        val names = listOf("r", "g", "b")
        return "colorchannelmixer=" + (0..8).joinToString(":") { names[it / 3] + names[it % 3] + "=" + n(m[it / 3 * 5 + it % 3].coerceIn(-2f, 2f)) }
    }

    private fun offsets(m: FloatArray) =
        "lutrgb=" + listOf("r", "g", "b").mapIndexed { i, c -> "$c='clip(val+(${n(m[i * 5 + 4])}),0,255)'" }.joinToString(":")

    fun videoFilter(state: EditState, lut: String?, maxHeight: Int = 0, lengthMs: Long = 0, shortSide: Int = 720): String {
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
        fun window(i: Int, size: Int, from: Long, to: Long) =
            ":enable='gte(t,${n(from / 1000.0)})" + (if (i == size - 1) "" else "*lt(t,${n(to / 1000.0)})") + "'"
        val colorKeys = state.contrastKeys.isNotEmpty() || state.saturationKeys.isNotEmpty()
        if (lengthMs > 0 && colorKeys) {
            // Kontras/saturasi mengubah matriks, jadi mixer ikut dipotong per waktu.
            val parts = segments(lengthMs) { t, q ->
                KeyParam.values().map { quantize(state.valueAt(it, state.inMs + t), q) }
            }
            parts.forEachIndexed { i, (from, to, v) ->
                val flat = base.copy(exposureKeys = emptyList(), contrastKeys = emptyList(), saturationKeys = emptyList(),
                    exposure = v[0], contrast = v[1], saturation = v[2]).matrix()
                out.add(mixer(flat) + window(i, parts.size, from, to))
                out.add(offsets(flat) + window(i, parts.size, from, to))
            }
        } else {
            out.add(mixer(m))
            if (state.exposureKeys.isEmpty() || lengthMs <= 0) out.add(offsets(m))
            else {
                // Satu lutrgb per potongan, diaktifkan lewat timeline FFmpeg.
                val parts = exposureSegments(state, lengthMs)
                parts.forEachIndexed { i, (from, to, value) ->
                    val flat = base.copy(exposureKeys = emptyList(), exposure = value)
                    out.add(offsets(flat.matrix()) + window(i, parts.size, from, to))
                }
            }
        }
        if (state.filter == "invert") out.add("negate")
        if (lut != null) out.add("lut3d=file=$lut")
        var label = 0
        state.fx.filter { it.on }.forEach { fx ->
            fun one(a: Float, b: Float, r: Float, values: Map<String, Float>) = FxStack.ffmpeg(fx.type, a, shortSide, "fx${label++}", b, r, fx.flareX, fx.flareY, values)
            if (!fx.animated || lengthMs <= 0) one(fx.amountAt(state.inMs), fx.blendAt(state.inMs), fx.radiusAt(state.inMs), fx.valuesAt(state.inMs))?.let { out.add(it) }
            else {
                val parts = segments(lengthMs) { t, q -> Triple(quantize(fx.amountAt(state.inMs + t), q), quantize(fx.blendAt(state.inMs + t), q), quantize(fx.radiusAt(state.inMs + t), q)) to
                    // Parameter lain dikuantisasi pada rentangnya sendiri.
                    FxParams.extras(fx.type).associate { p ->
                        val span = p.max - p.min
                        p.id to if (!p.keyframable || span <= 0f) fx.paramAt(p, state.inMs + t)
                            else p.min + quantize((fx.paramAt(p, state.inMs + t) - p.min) / span, q) * span
                    } }
                parts.forEachIndexed { i, (from, to, v) -> one(v.first.first, v.first.second, v.first.third, v.second)?.let { out.add(it + window(i, parts.size, from, to)) } }
            }
        }
        if (state.vignette) out.add("vignette")
        val canvas = ProjectCanvas.active
        if (canvas != null) {
            val color = "0x%06X".format(canvas.color and 0xFFFFFF)
            out.add("scale=${canvas.width}:${canvas.height}:force_original_aspect_ratio=decrease")
            out.add("pad=${canvas.width}:${canvas.height}:(ow-iw)/2:(oh-ih)/2:color=$color")
            out.add("setsar=1,fps=${canvas.fps}")
        } else if (maxHeight > 0) out.add("scale=-2:'min($maxHeight,ih)'")
        val even = "crop=trunc(iw/2)*2:trunc(ih/2)*2"
        val stamps = TextLayer.export
        if (stamps.isEmpty()) return (out + even).joinToString(",")
        // PNG diskalakan terhadap bingkai, jadi letaknya sama di semua resolusi.
        fun d(v: Float) = String.format(java.util.Locale.ROOT, "%.4f", v)
        fun sec(ms: Long) = String.format(java.util.Locale.ROOT, "%.3f", ms / 1000.0)
        val graph = StringBuilder(out.joinToString(",").ifEmpty { "null" }).append("[base0]")
        stamps.forEachIndexed { i, s ->
            val time = if (s.startMs <= 0 && s.endMs <= 0) "" else
                ":enable='between(t,${sec(s.startMs)},${if (s.endMs > 0) sec(s.endMs) else "1000000"})'"
            graph.append(";movie=${s.path}[img$i];[img$i][base$i]scale2ref=w='iw*${d(s.fraction)}':h='ow/mdar'[top$i][main$i];")
            graph.append("[main$i][top$i]overlay=x='W*${d(s.x)}-w/2':y='H*${d(s.y)}-h/2'$time")
            if (i < stamps.lastIndex) graph.append("[base${i + 1}]")
        }
        return graph.append(",").append(even).toString()
    }

    /** Perkiraan ukuran bingkai hasil; dipakai agar mask lingkaran tidak gepeng. */
    fun frameSize(state: EditState, size: Pair<Int, Int>, maxHeight: Int): Pair<Int, Int> {
        ProjectCanvas.active?.let { return it.width / 2 * 2 to it.height / 2 * 2 }
        val turned = state.rotation % 180 != 0
        var (w, h) = state.cropSize(if (turned) size.second else size.first, if (turned) size.first else size.second)
        if (maxHeight in 1 until h) {
            w = (w.toLong() * maxHeight / h).toInt()
            h = maxHeight
        }
        return maxOf(2, w / 2 * 2) to maxOf(2, h / 2 * 2)
    }

    fun args(state: EditState, input: String, output: String, overlay: String?, music: String?,
             lut: String?, hasAudio: Boolean, durationMs: Long,
             profile: ExportProfile = ExportProfiles.DEFAULT,
             clips: List<ClipInput> = emptyList(), size: Pair<Int, Int> = 1280 to 720): List<String> {
        val end = if (state.outMs > 0) state.outMs else durationMs
        require(end > state.inMs) { "rentang trim kosong" }
        val a = mutableListOf("-y", "-ss", n(state.inMs / 1000.0), "-t", n((end - state.inMs) / 1000.0), "-i", input)
        var next = 1
        var join = ""
        var videoIn = "[0:v]"
        var baseAudio = if (hasAudio) "[0:a]" else null
        var total = end - state.inMs
        if (clips.isNotEmpty()) {
            // Samakan ukuran, fps, dan format audio agar concat menerima semua klip.
            val (w, h) = size.first / 2 * 2 to size.second / 2 * 2
            val segments = listOf(ClipInput(input, state.inMs, end, hasAudio)) + clips
            val pads = StringBuilder()
            segments.forEachIndexed { i, c ->
                if (i > 0) a.addAll(listOf("-ss", n(c.inMs / 1000.0), "-t", n((c.outMs - c.inMs) / 1000.0), "-i", c.path))
                join += "[$i:v]scale=$w:$h:force_original_aspect_ratio=decrease,pad=$w:$h:(ow-iw)/2:(oh-ih)/2,setsar=1,fps=30,format=yuv420p[v$i];"
                join += if (c.hasAudio) "[$i:a]aresample=44100,aformat=sample_fmts=fltp:channel_layouts=stereo[a$i];"
                else "anullsrc=r=44100:cl=stereo,atrim=duration=${n((c.outMs - c.inMs) / 1000.0)},aformat=sample_fmts=fltp[a$i];"
                pads.append("[v$i][a$i]")
            }
            join += "${pads}concat=n=${segments.size}:v=1:a=1[cv][ca];"
            videoIn = "[cv]"
            baseAudio = "[ca]"
            next = segments.size
            total += clips.sumOf { it.outMs - it.inMs }
        }
        val source = frameSize(state, size, 0)
        var graph = join + videoIn + videoFilter(state, lut, profile.videoHeight, total, minOf(source.first, source.second))
        graph += if (overlay != null && state.overlayFullFrame) {
            a.addAll(listOf("-i", overlay))
            // scale2ref menjamin ukuran lapisan persis sama dengan dasar (syarat filter blend).
            "[base];[${next++}:v][base]scale2ref=w=iw:h=ih[top][ref];" + when (state.blend) {
                "multiply", "screen" -> "[ref]format=gbrp[bg];[top]format=gbrp[fg];[bg][fg]blend=all_mode=${state.blend}[v]"
                else -> "[ref][top]overlay=0:0[v]"
            }
        } else if (overlay != null) {
            a.addAll(listOf("-i", overlay))
            "[base];[${next++}:v]scale=360:-2,format=rgba,colorchannelmixer=aa=${n(state.opacity)}[top];[base][top]overlay=W-w-16:H-h-16[v]"
        } else "[v]"
        // Keluaran filter dipetakan dengan label; stream masukan tanpa kurung.
        var audio = if (clips.isNotEmpty()) "[ca]" else if (hasAudio) "0:a" else null
        if (music != null) {
            a.addAll(listOf("-i", music))
            val delay = (state.track2OffsetMs - state.inMs).coerceAtLeast(0)
            val chain = ";[$next:a]volume=${n(state.track2Volume)},adelay=delays=$delay:all=1"
            graph += if (baseAudio != null) "$chain[m];$baseAudio[m]amix=inputs=2:duration=first[a]" else "$chain,apad[a]"
            audio = "[a]"
        }
        a.addAll(listOf("-filter_complex", graph, "-map", "[v]"))
        audio?.let { a.addAll(listOf("-map", it, "-c:a", "aac", "-b:a", "128k")) }
        a.addAll(listOf("-c:v", "h264_mediacodec", "-b:v", profile.videoBitrate, "-pix_fmt", "yuv420p", "-shortest", "-movflags", "+faststart", output))
        return a
    }

    private class Info(val video: Boolean, val audio: Boolean, val size: Pair<Int, Int>)

    private fun probe(context: Context, uri: Uri): Info {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(context, uri)
            fun int(key: Int) = r.extractMetadata(key)?.toIntOrNull() ?: 0
            val w = int(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            val h = int(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            val turned = int(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0
            Info(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) != null,
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) != null,
                if (w <= 0 || h <= 0) 1280 to 720 else if (turned) h to w else w to h)
        } finally {
            r.release()
        }
    }

    /** Sinkron; panggil di luar main thread. */
    fun render(context: Context, uri: Uri, state: EditState, durationMs: Long, engine: EditorEngine, sink: AssetSink,
               profile: ExportProfile = ExportProfiles.DEFAULT): MediaAsset {
        val dir = File(context.cacheDir, "editor-render").apply { deleteRecursively(); mkdirs() }
        try {
            // Potongan dari sumber yang sama cukup disalin sekali.
            val copies = HashMap<String, String>()
            fun local(source: String, name: String) = if (source.isEmpty()) null else copies.getOrPut(source) {
                File(dir, name).also { file ->
                    context.contentResolver.openInputStream(Uri.parse(source))!!.use { i -> file.outputStream().use { i.copyTo(it) } }
                }.absolutePath
            }
            val main = probe(context, uri)
            require(main.video) { "media ini bukan video" }
            val clips = state.clips.mapIndexed { i, c ->
                val info = probe(context, Uri.parse(c.uri))
                ClipInput(local(c.uri, "clip$i")!!, c.inMs, c.outMs, info.audio)
            }
            val out = File(dir, "out.mp4")
            // Mode sebingkai: opasitas & mask dibakar ke PNG oleh kode yang sama dengan preview foto.
            val top = if (!state.overlayFullFrame) local(state.overlay, "top") else {
                val source = checkNotNull(PhotoRenderer(context).overlay(state.overlay)) { "overlay tidak bisa dibuka" }
                val (w, h) = frameSize(state, main.size, profile.videoHeight)
                val layer = OverlayLayer.build(source, w, h, state.blend, state.mask, state.opacity)
                File(dir, "top.png").also { f -> f.outputStream().use { check(layer.compress(Bitmap.CompressFormat.PNG, 100, it)) } }.absolutePath
            }
            val args = args(state, local(uri.toString(), "in")!!, out.absolutePath, top,
                local(state.track2, "music"), local(state.lut, "look.cube"), main.audio, durationMs, profile, clips, main.size)
            val result = ModuleRouter(context).route(ModuleId.CONVERTER,
                ModulePayload(ModuleActions.EDITOR_RENDER, params = mapOf("args" to JSONArray(args).toString())))
            if (result !is ModuleResult.Success) error((result as? ModuleResult.Failure)?.reason ?: "Modul Converter tidak tersedia")
            return engine.commit(out, VailsFiles.convertedDir(context), "render.mp4", "video/mp4", sink)
        } finally {
            dir.deleteRecursively()
        }
    }
}
