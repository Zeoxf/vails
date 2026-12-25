package com.vails.features.editor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.vails.contract.*

/** Media aktif + pekerjaan ekspor di atas [EditorEngine]. Tidak membuat View; semua tier memakainya. */
class EditorSession(private val context: Context, private val say: (String) -> Unit) {
    val engine = EditorEngine()
    val renderer = PhotoRenderer(context)
    var source: Uri? = null
        private set
    var bitmap: Bitmap? = null
        private set
    var durationMs = 0L
        private set
    var meter: LevelMeter? = null
        private set
    var hasVideo = false
        private set
    /** Frame diam untuk preview video berfilter. */
    var frame: Bitmap? = null
        private set
    private var wantedFrame = 0L
    private var decoding = false
    var timeMs = 0L
    var profile = ExportProfiles.DEFAULT
    private var busy = false
    private val main = Handler(Looper.getMainLooper())

    val isTimed get() = durationMs > 0
    val endMs get() = engine.state.outMs.takeIf { it > 0 } ?: durationMs
    /** Panjang ruler; foto memakai 10 detik semu untuk keyframe. */
    val lengthMs get() = if (durationMs > 0) if (engine.state.clips.isEmpty()) durationMs else endMs + engine.state.clips.sumOf { it.lengthMs } else 10_000L

    /** Muat media tanpa menyentuh riwayat edit. @return false bila tidak terbaca. */
    fun load(uri: Uri): Boolean = (loadPhoto(uri) || loadTimed(uri)).also { if (it) { meter = null; frame = null } }

    /** @return pesan penolakan, atau null bila klip tersambung. */
    fun addClip(uri: Uri): String? {
        val st = engine.state
        if (!hasVideo) return "buka video utama dulu"
        if (st.clips.size >= MAX_CLIPS) return "maksimal 6 klip sambungan"
        val ms = runCatching {
            check(retrieve(uri) { it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) } != null)
            MediaTrimmer.durationMs(context, uri)
        }.getOrDefault(0L)
        if (ms <= 0) return "klip bukan video yang bisa dibaca"
        engine.apply(st.copy(clips = st.clips + Clip(uri.toString(), ms)))
        return null
    }

    /** Posisi ruler → berkas & waktu di dalamnya (media utama, lalu klip sambungan). */
    private fun locate(main: Uri, ms: Long): Pair<Uri, Long> {
        val clips = engine.state.clips
        var rest = ms - endMs
        if (clips.isEmpty() || rest < 0) return main to ms
        for (c in clips) {
            if (rest < c.lengthMs) return Uri.parse(c.uri) to c.inMs + rest
            rest -= c.lengthMs
        }
        return clips.last().let { Uri.parse(it.uri) to it.outMs }
    }

    fun open(uri: Uri): Boolean = load(uri).also { if (it) { engine.reset(); timeMs = 0 } }

    private fun loadTimed(uri: Uri) = runCatching {
        val ms = MediaTrimmer.durationMs(context, uri)
        check(ms > 0)
        durationMs = ms; bitmap = null; source = uri
        hasVideo = runCatching { retrieve(uri) { it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) != null } }.getOrDefault(false)
    }.isSuccess

    private fun loadPhoto(uri: Uri) = runCatching {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, o) }
        o.inSampleSize = 1
        while (maxOf(o.outWidth, o.outHeight) / o.inSampleSize > 2048) o.inSampleSize *= 2
        o.inJustDecodeBounds = false
        bitmap = context.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, o) }!!
        source = uri; durationMs = 0; hasVideo = false
    }.isSuccess

    private fun <T> retrieve(uri: Uri, block: (MediaMetadataRetriever) -> T): T {
        val r = MediaMetadataRetriever()
        return try { r.setDataSource(context, uri); block(r) } finally { r.release() }
    }

    /** Dekode di latar; permintaan beruntun digabung, hanya posisi terakhir yang dikejar. */
    /** Frame mentah untuk thumbnail preset. */
    val thumbnailSource: Bitmap? get() = bitmap ?: frame

    fun requestFrame(ms: Long, done: () -> Unit) {
        val uri = source?.takeIf { hasVideo } ?: return
        wantedFrame = ms
        if (decoding) return
        decoding = true
        val (file, at) = locate(uri, ms)
        Thread {
            val decoded = runCatching {
                retrieve(file) { it.getFrameAtTime(at * 1000, MediaMetadataRetriever.OPTION_CLOSEST) }
            }.getOrNull()
            main.post {
                decoding = false
                val stale = source != uri
                if (!stale) { frame = decoded; done() }
                if (stale || wantedFrame != ms) requestFrame(wantedFrame, done)
            }
        }.start()
    }

    /** Di video, overlay sisipan pojok tidak digambar di preview; mode Blend/Mask (sebingkai) digambar. */
    fun preview(draft: EditState = engine.state): Bitmap? = (bitmap ?: frame)?.let { b ->
        val k = minOf(1f, 720f / maxOf(b.width, b.height))
        val small = if (k < 1f) Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true) else b
        if (bitmap == null) renderer.renderVideoFrame(small, draft, timeMs, profile.videoHeight, b.width to b.height)
        else renderer.render(small, draft, timeMs)
    }

    fun snapshot(tier: EditorTier) = EditorProject(source?.toString() ?: "", tier, engine.state, profile.id)

    /** Satu pekerjaan berat sekaligus, di luar main thread. */
    var exportListener: ExportListener? = null
    var gpuEffects: ((EditState) -> List<androidx.media3.common.Effect>)? = null

    private fun <T> job(running: String, failed: String, work: () -> T, export: Boolean = false, done: (T) -> Unit) {
        if (busy) return say("masih memproses…")
        busy = true
        say(running)
        if (export) {
            com.vails.contract.ExportProgress.reset()
            exportListener?.started((endMs - engine.state.inMs).coerceAtLeast(0))
        }
        Thread {
            val result = runCatching(work)
            main.post {
                busy = false
                // Galat di callback UI tidak boleh menjatuhkan aplikasi.
                try {
                    result.onSuccess(done).onFailure { say(failed) }
                    if (export) result.onSuccess { exportListener?.finished(it as? com.vails.contract.MediaAsset) }
                        .onFailure { exportListener?.failed(failed + GpuExport.lastError) }
                } catch (t: Throwable) {
                    if (!Failures.recoverable(t)) throw t
                    Failures.report("editor", "hasil pekerjaan", t)
                }
            }
        }.start()
    }

    private fun sink(): AssetSink? = ModuleRouter.defaultAssetSink.also { if (it == null) say("pustaka belum siap") }

    val exportPlan get() = engine.state.exportPlan(isTimed, hasVideo, profile != ExportProfiles.DEFAULT)

    /** Tombol ekspor utama: tidak pernah membuang editan video secara diam-diam. */
    private fun gpuRender() {
        val uri = source ?: return
        val sink = sink() ?: return
        val st = engine.state
        val p = profile
        val end = endMs
        // Bitmap LUT dipanggang di thread utama, sebelum pekerjaan dimulai.
        val effects = runCatching { gpuEffects!!.invoke(st) + listOfNotNull(GpuExport.presentation(ProjectCanvas.active)) }
            .getOrElse { return say("efek GPU gagal disiapkan") }
        val bitrate = (p.videoBitrate.removeSuffix("M").toFloatOrNull() ?: 5f) * 1_000_000
        val dir = VailsFiles.convertedDir(context)
        job("merender di GPU…", "render gagal", {
            engine.export(context.cacheDir, dir, "vails_${System.currentTimeMillis()}.mp4", "video/mp4", sink) { file ->
                GpuExport.run(context, uri, st, end, effects, bitrate.toInt(), file)
            }
        }, export = true) { say("tersimpan: ${it.title}") }
    }

    fun export() {
        val uri = source ?: return say("belum ada media")
        if (isTimed && hasVideo && GpuExport.supports(engine.state) && gpuEffects != null) return gpuRender()
        GpuExport.lastError = ""
        GpuExport.note = ""
        // Kanvas project harus ikut ke hasil, walau tidak ada editan lain.
        if (ProjectCanvas.active != null && isTimed && hasVideo) return renderVideo()
        when (exportPlan) {
            ExportPlan.RENDER_VIDEO -> return renderVideo()
            ExportPlan.MIX_AUDIO -> return master(0)
            else -> Unit
        }
        val sink = sink() ?: return
        val st = engine.state
        val cache = context.cacheDir
        val dir = VailsFiles.convertedDir(context)
        if (isTimed) {
            val end = endMs
            if (end <= st.inMs) return say("titik akhir harus setelah awal")
            job("memotong…", "trim gagal (codec tidak didukung?), sumber utuh", {
                // Nama & MIME bergantung pada isi, yang baru diketahui setelah trim.
                val probe = java.io.File.createTempFile("trim-", ".tmp", cache)
                try {
                    val video = MediaTrimmer.trim(context, uri, st.inMs, end, probe)
                    engine.commit(probe, dir, if (video) "trim.mp4" else "trim.m4a", if (video) "video/mp4" else "audio/mp4", sink)
                } finally {
                    probe.delete()
                }
            }, export = true) { say("tersimpan: ${it.title}") }
        } else {
            val src = bitmap ?: return say("belum ada foto")
            val p = profile
            val at = timeMs
            job("mengekspor…", "ekspor gagal, sumber tetap utuh", {
                engine.export(cache, dir, "edit.${p.ext}", p.mime, sink) { stage ->
                    var out = renderer.render(src, st, at)
                    val (w, h) = p.fit(out.width, out.height)
                    if (w != out.width || h != out.height) out = Bitmap.createScaledBitmap(out, w, h, true)
                    if (st.text.isNotEmpty() || st.layers.isNotEmpty()) {
                        if (!out.isMutable || out === src) out = out.copy(Bitmap.Config.ARGB_8888, true)
                        LayerStack.draw(context, out, st.layers)
                        if (st.text.isNotEmpty()) TextLayer.draw(out, st)
                    }
                    val format = if (p.ext == "png") Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                    stage.outputStream().use { check(out.compress(format, p.quality, it)) }
                }
            }, export = true) { say("tersimpan: ${it.title}") }
        }
    }

    fun master(fadeMs: Long) {
        val uri = source?.takeIf { isTimed } ?: return say("buka audio/video dulu")
        val sink = sink() ?: return
        val st = engine.state
        val to = endMs
        if (to <= st.inMs) return say("titik akhir harus setelah awal")
        job("memproses audio…", "mastering gagal, sumber tetap utuh", {
            engine.export(context.cacheDir, VailsFiles.convertedDir(context), "master.wav", "audio/wav", sink) { stage ->
                AudioMaster.export(context, uri, st.inMs, to, fadeMs, stage,
                    st.track2.takeIf { it.isNotEmpty() }?.let { Uri.parse(it) }, st.track2OffsetMs, st.track2Volume)
            }
        }, export = true) { say("tersimpan: ${it.title}") }
    }

    fun renderVideo() {
        val uri = source?.takeIf { isTimed } ?: return say("buka video dulu")
        val sink = sink() ?: return
        val st = engine.state
        val p = profile
        val length = durationMs
        job("merender video…", "render gagal (FFmpeg/Converter siap?). Sumber utuh; kembalikan efek ke Asli untuk memotong saja", {
            val files = ArrayList<java.io.File>()
            fun stamp(art: Bitmap, fraction: Float, x: Float, y: Float, start: Long, end: Long): TextLayer.Stamp {
                val png = java.io.File(context.cacheDir, "cap-${files.size}.png").also { files.add(it) }
                png.outputStream().use { check(art.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                return TextLayer.Stamp(png.path, fraction, x, y, start, end)
            }
            try {
                val stamps = st.layers.filter { !it.hidden }.mapNotNull { l ->
                    LayerStack.bitmap(context, l)?.let { (art, fraction) -> stamp(art, fraction, l.x, l.y, l.startMs, l.endMs) }
                }.toMutableList()
                if (st.text.isNotEmpty()) TextLayer.bitmap(st).let { stamps.add(stamp(it, TextLayer.fraction(it), st.textX, st.textY, 0, 0)) }
                TextLayer.export = stamps
                VideoRender.render(context, uri, st, length, engine, sink, p)
            } finally {
                TextLayer.export = emptyList()
                files.forEach { it.delete() }
            }
        }, export = true) { say("tersimpan: ${it.title}") }
    }

    fun analyze(onDone: () -> Unit) {
        val uri = source?.takeIf { isTimed } ?: return say("buka audio/video dulu")
        val length = durationMs
        job("menganalisis audio…", "audio tidak bisa dianalisis", { AudioAnalyzer.analyze(context, uri, length) }) {
            if (source != uri) return@job
            meter = it
            onDone()
            say("puncak %.1f dBFS · RMS %.1f dBFS".format(it.peakDb, it.rmsDb))
        }
    }
}
