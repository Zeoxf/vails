package com.vails.features.editor

import android.app.Activity
import android.content.Intent
import android.graphics.*
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.*
import com.vails.contract.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** UI bertingkat di atas satu [EditorEngine]; ganti tier tidak membuang proyek. */
class EditorStage(private val activity: Activity, private val container: ViewGroup) : EmbeddedStage {
    private val engine = EditorEngine()
    private var tiers = EditorCapabilities.effectiveTiers(emptyList<String>())
    private var requested = emptyList<String>()
    private var tier = EditorTier.SIMPLE
    private var source: Uri? = null
    private var bitmap: Bitmap? = null
    private var timeMs = 0L
    private var png = false
    private var durationMs = 0L
    private var busy = false
    private var wave: Bitmap? = null
    private var overlayCache: Pair<String, Bitmap?> = "" to null
    private var lutCache: Pair<String, CubeLut?> = "" to null
    private val preview = ImageView(activity).apply { adjustViewBounds = true }
    private val status = TextView(activity)
    private val video = VideoView(activity)
    private var slot = 1
    private var curve: CurveView? = null
    private val stopAtEnd = object : Runnable {
        override fun run() {
            if (!video.isPlaying) return
            val end = engine.state.outMs.takeIf { it > 0 } ?: durationMs
            if (video.currentPosition >= end) video.pause() else video.postDelayed(this, 100)
        }
    }
    private val panel = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val projectFile get() = File(activity.filesDir, if (slot == 1) "editor/project.json" else "editor/project$slot.json")

    override fun create(intent: Intent?, state: Bundle?) {
        intent?.getStringExtra(EditorCapabilities.PARAM_TIERS)?.let { requested = it.split(",") }
        refreshTiers()
        val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 8, 24, 24) }
        root.addView(status)
        root.addView(preview, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(video, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(ScrollView(activity).apply { addView(panel) }, LinearLayout.LayoutParams(-1, 0, 1f))
        container.addView(root)
        state?.getString("project")?.let { restore(it) }
        rebuild()
    }

    private fun refreshTiers() {
        tiers = EditorCapabilities.effectiveTiers(requested, EditorPresets.tiers(VailsFiles.packsDir(activity)))
        if (tier !in tiers) tier = EditorTier.SIMPLE
    }

    private fun row(vararg items: Pair<String, () -> Unit>) {
        val line = LinearLayout(activity)
        items.forEach { (label, action) ->
            line.addView(Button(activity).apply { text = label; setOnClickListener { action() } })
        }
        panel.addView(HorizontalScrollView(activity).apply { addView(line) })
    }

    private fun edit(next: EditState) { engine.apply(next); render() }

    private fun rebuild() {
        panel.removeAllViews()
        refreshTiers()
        curve = null
        val s = { engine.state }
        row("Buka media" to ::pick, "Undo" to { engine.undo(); render() }, "Redo" to { engine.redo(); render() }, "Ekspor" to ::export)
        row(*tiers.map { t -> t.label to { tier = t; rebuild() } }.toTypedArray())
        when (tier) {
            EditorTier.SIMPLE -> {
                row("Sepia" to { edit(s().copy(filter = "sepia")) }, "Negatif" to { edit(s().copy(filter = "invert")) })
                row("Filter: Asli" to { edit(s().copy(filter = "none")) }, "Mono" to { edit(s().copy(filter = "mono")) }, "Fade" to { edit(s().copy(filter = "fade")) })
                row("Terang +" to { edit(s().copy(exposure = s().exposure + .05f)) }, "Terang −" to { edit(s().copy(exposure = s().exposure - .05f)) },
                    "Kontras +" to { edit(s().copy(contrast = s().contrast + .1f)) }, "Saturasi +" to { edit(s().copy(saturation = s().saturation + .1f)) })
                row("Kontras −" to { edit(s().copy(contrast = (s().contrast - .1f).coerceAtLeast(0f))) },
                    "Saturasi −" to { edit(s().copy(saturation = (s().saturation - .1f).coerceAtLeast(0f))) },
                    "Reset" to { edit(EditState()) })
                row("Efek: Vignette" to { edit(s().copy(vignette = !s().vignette)) }, "Putar 90°" to { edit(s().copy(rotation = (s().rotation + 90) % 360)) })
                row(*listOf("none", "1:1", "4:5", "16:9", "9:16").map { r ->
                    (if (r == "none") "Crop: Utuh" else r) to { edit(s().copy(crop = r)) }
                }.toTypedArray())
            }
            EditorTier.TIMELINE -> {
                panel.addView(TextView(activity).apply { text = "Ruler ${TimeFormat.clock(if (durationMs > 0) durationMs else 10000)} · track: Foto, Keyframe exposure" })
                panel.addView(SeekBar(activity).apply {
                    max = if (durationMs > 0) durationMs.toInt() else 10000; progress = timeMs.toInt()
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(b: SeekBar, p: Int, user: Boolean) { timeMs = p.toLong(); if (user && durationMs > 0) video.seekTo(p); render() }
                        override fun onStartTrackingTouch(b: SeekBar) {}
                        override fun onStopTrackingTouch(b: SeekBar) {}
                    })
                })
                fun key(v: Float, ease: Boolean) = edit(s().copy(exposureKeys =
                    (s().exposureKeys.filter { it.timeMs != timeMs } + Keyframe(timeMs, v, ease)).sortedBy { it.timeMs }))
                curve = CurveView(activity, { engine.state.exposureKeys }, if (durationMs > 0) durationMs else 10000) {
                    edit(s().copy(exposureKeys = it))
                }.also { panel.addView(it, LinearLayout.LayoutParams(-1, 280)) }
                row("Ease/Linear titik" to {
                    curve?.selected?.let { t -> edit(s().copy(exposureKeys = s().exposureKeys.map { if (it.timeMs == t) it.copy(ease = !it.ease) else it })) }
                    Unit
                }, "Hapus titik" to {
                    curve?.selected?.let { t -> edit(s().copy(exposureKeys = s().exposureKeys.filter { it.timeMs != t })) }
                    Unit
                })
                if (durationMs > 0) {
                    row("Track 2: pilih audio" to ::pickTrack2, "Mulai di scrubber" to { edit(s().copy(track2OffsetMs = timeMs)) },
                        "Vol −" to { edit(s().copy(track2Volume = (s().track2Volume - .1f).coerceAtLeast(0f))) },
                        "Vol +" to { edit(s().copy(track2Volume = (s().track2Volume + .1f).coerceAtMost(1f))) },
                        "Lepas" to { edit(s().copy(track2 = "")) })
                    row("Campur → WAV" to { master(0) }, "Overlay video" to { openImage(REQ_OVERLAY) }, "Render video" to ::renderVideo)
                }
                row("◆ Linear +" to { key(s().exposureAt(timeMs) + .1f, false) }, "◆ Ease −" to { key(s().exposureAt(timeMs) - .1f, true) },
                    "Hapus ◆" to { edit(s().copy(exposureKeys = emptyList())) })
                row(*(1..3).map { n -> (if (n == slot) "● Slot $n" else "Slot $n") to { slot = n; rebuild() } }.toTypedArray())
                row("Simpan proyek" to ::saveProject, "Muat proyek" to { runCatching { restore(projectFile.readText()) }.onFailure { say("Proyek tidak bisa dimuat") }; rebuild() })
            }
            EditorTier.STUDIO -> {
                row("Grade: Netral" to { edit(s().copy(grade = "none")) }, "Warm" to { edit(s().copy(grade = "warm")) }, "Cool" to { edit(s().copy(grade = "cool")) })
                row("Impor LUT .cube" to ::pickLut, "Lepas LUT" to { edit(s().copy(lut = "")) })
                row("Overlay foto" to { openImage(REQ_OVERLAY) }, "Normal" to { edit(s().copy(blend = "normal")) },
                    "Multiply" to { edit(s().copy(blend = "multiply")) }, "Screen" to { edit(s().copy(blend = "screen")) })
                row("Opasitas −" to { edit(s().copy(opacity = (s().opacity - .1f).coerceAtLeast(0f))) },
                    "Opasitas +" to { edit(s().copy(opacity = (s().opacity + .1f).coerceAtMost(1f))) },
                    "Lepas overlay" to { edit(s().copy(overlay = "")) }, "Level audio" to ::analyze)
                val presets = EditorPresets.load(VailsFiles.packsDir(activity))
                if (presets.isNotEmpty()) row(*presets.map { p ->
                    p.label to {
                        edit(s().copy(exposure = p.exposure, contrast = p.contrast, saturation = p.saturation,
                            filter = p.filter, grade = p.grade, vignette = p.vignette,
                            lut = p.lut?.let { Uri.fromFile(it).toString() } ?: ""))
                    }
                }.toTypedArray())
                row(*listOf("none" to "Mask: Tanpa", "circle" to "Lingkaran", "left" to "Gradasi kiri", "top" to "Gradasi atas").map { (id, label) ->
                    label to { edit(s().copy(mask = id)) }
                }.toTypedArray())
                if (durationMs > 0) row("Master audio (WAV)" to { master(0) }, "Master + fade 2 dtk" to { master(2000) })
                row("Ekspor JPEG" to { png = false; export() }, "Ekspor PNG" to { png = true; export() })
            }
        }
        if (durationMs > 0) {
            row("▶ Putar rentang" to ::play, "⏸ Jeda" to { video.pause() })
            trimBar("Awal", engine.state.inMs) { edit(s().copy(inMs = it)) }
            trimBar("Akhir", engine.state.outMs.takeIf { it > 0 } ?: durationMs) { edit(s().copy(outMs = it)) }
        }
        render()
    }

    private fun play() {
        wave = null
        render()
        video.removeCallbacks(stopAtEnd)
        video.seekTo(engine.state.inMs.toInt())
        video.start()
        video.post(stopAtEnd)
    }

    private fun trimBar(label: String, value: Long, set: (Long) -> Unit) {
        val text = TextView(activity).apply { this.text = "$label ${TimeFormat.clock(value)}" }
        panel.addView(text)
        panel.addView(SeekBar(activity).apply {
            max = durationMs.toInt(); progress = value.toInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(b: SeekBar, p: Int, user: Boolean) { text.text = "$label ${TimeFormat.clock(p.toLong())}" }
                override fun onStartTrackingTouch(b: SeekBar) {}
                override fun onStopTrackingTouch(b: SeekBar) { set(b.progress.toLong()) }
            })
        })
    }

    private fun say(text: String) { status.text = "${tier.label} · $text" }

    private fun render() {
        val playable = durationMs > 0 && wave == null
        video.visibility = if (playable) View.VISIBLE else View.GONE
        preview.visibility = if (playable) View.GONE else View.VISIBLE
        preview.setImageBitmap(if (bitmap == null) wave else bitmap?.let { b ->
            val k = minOf(1f, 720f / maxOf(b.width, b.height))
            draw(if (k < 1f) Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true) else b)
        })
        curve?.invalidate()
        say(if (durationMs > 0) "video/audio: hanya trim yang diekspor" else if (bitmap == null) "buka media untuk mulai" else "%.1f dtk · %d keyframe".format(timeMs / 1000f, engine.state.exposureKeys.size))
    }

    private fun draw(src: Bitmap): Bitmap {
        val st = engine.state
        val turned = if (st.rotation == 0) src else
            Bitmap.createBitmap(src, 0, 0, src.width, src.height, Matrix().apply { postRotate(st.rotation.toFloat()) }, true)
        val (w, h) = st.cropSize(turned.width, turned.height)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(st.matrix(timeMs)) }
        c.drawBitmap(turned, (w - turned.width) / 2f, (h - turned.height) / 2f, paint)
        lut(st.lut)?.let { l ->
            val px = IntArray(w * h)
            out.getPixels(px, 0, w, 0, 0, w, h)
            for (i in px.indices) px[i] = l.apply(px[i])
            out.setPixels(px, 0, w, 0, 0, w, h)
        }
        overlayBitmap(st.overlay)?.let { top ->
            val area = RectF(0f, 0f, w.toFloat(), h.toFloat())
            val layer = c.saveLayer(area, Paint().apply {
                alpha = (st.opacity * 255).toInt()
                xfermode = when (st.blend) {
                    "multiply" -> PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
                    "screen" -> PorterDuffXfermode(PorterDuff.Mode.SCREEN)
                    else -> null
                }
            })
            c.drawBitmap(top, null, area, Paint(Paint.FILTER_BITMAP_FLAG))
            val shader = when (st.mask) {
                "circle" -> RadialGradient(w / 2f, h / 2f, minOf(w, h) / 2f, intArrayOf(-1, -1, 0), floatArrayOf(0f, .7f, 1f), Shader.TileMode.CLAMP)
                "left" -> LinearGradient(0f, 0f, w.toFloat(), 0f, -1, 0, Shader.TileMode.CLAMP)
                "top" -> LinearGradient(0f, 0f, 0f, h.toFloat(), -1, 0, Shader.TileMode.CLAMP)
                else -> null
            }
            if (shader != null) c.drawRect(area, Paint().apply {
                this.shader = shader
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            })
            c.restoreToCount(layer)
        }
        if (st.vignette) c.drawPaint(Paint().apply {
            shader = RadialGradient(w / 2f, h / 2f, maxOf(w, h) * .7f, intArrayOf(0, 0, 0xB0000000.toInt()), floatArrayOf(0f, .6f, 1f), Shader.TileMode.CLAMP)
        })
        return out
    }

    private fun pick() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*", "audio/*"))
        runCatching { activity.startActivityForResult(i, REQ) }.onFailure { say("Pemilih berkas tidak tersedia") }
    }

    private fun lut(uri: String): CubeLut? {
        if (lutCache.first != uri) lutCache = uri to runCatching {
            activity.contentResolver.openInputStream(Uri.parse(uri))!!.bufferedReader().use { CubeLut.parse(it.readText()) }
        }.getOrNull()
        return lutCache.second
    }

    private fun load(uri: Uri) = loadPhoto(uri) || loadTimed(uri)

    private fun loadTimed(uri: Uri) = runCatching {
        val ms = MediaTrimmer.durationMs(activity, uri)
        check(ms > 0)
        durationMs = ms; bitmap = null; wave = null; source = uri
        video.setVideoURI(uri)
    }.isSuccess

    private fun open(uri: Uri) {
        if (load(uri)) { engine.reset(); timeMs = 0; rebuild() } else say("Media tidak bisa dibuka")
    }

    private fun loadPhoto(uri: Uri) = runCatching {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        activity.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, o) }
        o.inSampleSize = 1
        while (maxOf(o.outWidth, o.outHeight) / o.inSampleSize > 2048) o.inSampleSize *= 2
        o.inJustDecodeBounds = false
        bitmap = activity.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, o) }!!
        source = uri; durationMs = 0; wave = null
        video.stopPlayback()
    }.isSuccess

    override fun result(requestCode: Int, resultCode: Int, data: Intent?) {
        val uri = data?.data ?: return
        if (requestCode !in REQ..REQ_TRACK2 || resultCode != Activity.RESULT_OK) return
        runCatching { activity.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        if (requestCode == REQ_LUT) {
            if (lut(uri.toString()) != null) edit(engine.state.copy(lut = uri.toString())) else say("LUT .cube tidak valid")
        } else if (requestCode == REQ_OVERLAY) {
            if (overlayBitmap(uri.toString()) != null) edit(engine.state.copy(overlay = uri.toString())) else say("Overlay tidak bisa dibuka")
        } else if (requestCode == REQ_TRACK2) {
            edit(engine.state.copy(track2 = uri.toString()))
            say("track 2 terpasang")
        } else open(uri)
    }

    private fun openImage(code: Int) {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
        runCatching { activity.startActivityForResult(i, code) }.onFailure { say("Pemilih berkas tidak tersedia") }
    }

    private fun overlayBitmap(uri: String): Bitmap? {
        if (overlayCache.first != uri) overlayCache = uri to runCatching {
            val o = BitmapFactory.Options().apply { inSampleSize = 2 }
            activity.contentResolver.openInputStream(Uri.parse(uri))!!.use { BitmapFactory.decodeStream(it, null, o) }
        }.getOrNull()
        return overlayCache.second
    }

    private fun analyze() {
        val uri = source?.takeIf { durationMs > 0 } ?: return say("buka audio/video dulu")
        if (busy) return
        busy = true
        say("menganalisis audio…")
        Thread {
            val result = runCatching { AudioAnalyzer.analyze(activity, uri, durationMs) }
            activity.runOnUiThread {
                busy = false
                if (source != uri) return@runOnUiThread
                result.onSuccess { meter ->
                    val image = Bitmap.createBitmap(meter.peaks.size * 3, 200, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(image)
                    val paint = Paint().apply { color = Color.rgb(70, 140, 220) }
                    meter.peaks.forEachIndexed { i, p -> canvas.drawRect(i * 3f, 100 - p * 100, i * 3f + 2, 101 + p * 100, paint) }
                    wave = image
                    render()
                    say("puncak %.1f dBFS · RMS %.1f dBFS".format(meter.peakDb, meter.rmsDb))
                }.onFailure { say("audio tidak bisa dianalisis") }
            }
        }.start()
    }

    private fun pickTrack2() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*")
        runCatching { activity.startActivityForResult(i, REQ_TRACK2) }.onFailure { say("Pemilih berkas tidak tersedia") }
    }

    private fun pickLut() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        runCatching { activity.startActivityForResult(i, REQ_LUT) }.onFailure { say("Pemilih berkas tidak tersedia") }
    }

    private fun exportTrim(uri: Uri) {
        if (busy) return
        val sink = ModuleRouter.defaultAssetSink ?: return say("pustaka belum siap")
        val st = engine.state
        val end = if (st.outMs > 0) st.outMs else durationMs
        if (end <= st.inMs) return say("titik akhir harus setelah awal")
        busy = true
        say("memotong…")
        Thread {
            val stage = File(activity.cacheDir, "editor-trim.tmp")
            val done = runCatching {
                val video = MediaTrimmer.trim(activity, uri, st.inMs, end, stage)
                engine.commit(stage, VailsFiles.convertedDir(activity), if (video) "trim.mp4" else "trim.m4a",
                    if (video) "video/mp4" else "audio/mp4", sink)
            }
            stage.delete()
            activity.runOnUiThread {
                busy = false
                done.onSuccess { say("tersimpan: ${it.title}") }.onFailure { say("trim gagal (codec tidak didukung?), sumber utuh") }
            }
        }.start()
    }

    private fun master(fadeMs: Long) {
        val uri = source?.takeIf { durationMs > 0 } ?: return
        if (busy) return
        val sink = ModuleRouter.defaultAssetSink ?: return say("pustaka belum siap")
        val from = engine.state.inMs
        val to = engine.state.outMs.takeIf { it > 0 } ?: durationMs
        if (to <= from) return say("titik akhir harus setelah awal")
        busy = true
        val st = engine.state
        say("memproses audio…")
        Thread {
            val stage = File(activity.cacheDir, "editor-master.tmp")
            val done = runCatching {
                AudioMaster.export(activity, uri, from, to, fadeMs, stage,
                    st.track2.takeIf { it.isNotEmpty() }?.let { Uri.parse(it) }, st.track2OffsetMs, st.track2Volume)
                engine.commit(stage, VailsFiles.convertedDir(activity), "master.wav", "audio/wav", sink)
            }
            stage.delete()
            activity.runOnUiThread {
                busy = false
                done.onSuccess { say("tersimpan: ${it.title}") }.onFailure { say("mastering gagal, sumber tetap utuh") }
            }
        }.start()
    }

    private fun renderVideo() {
        val uri = source?.takeIf { durationMs > 0 } ?: return
        if (busy) return
        val sink = ModuleRouter.defaultAssetSink ?: return say("pustaka belum siap")
        val st = engine.state
        busy = true
        say("merender video…")
        Thread {
            val done = runCatching { VideoRender.render(activity, uri, st, durationMs, engine, sink) }
            activity.runOnUiThread {
                busy = false
                done.onSuccess { say("tersimpan: ${it.title}") }.onFailure { say("render gagal: ${it.message}") }
            }
        }.start()
    }

    private fun export() {
        source?.takeIf { durationMs > 0 }?.let { return exportTrim(it) }
        val src = bitmap ?: return say("belum ada foto")
        val sink = ModuleRouter.defaultAssetSink ?: return say("pustaka belum siap")
        val ext = if (png) "png" else "jpg"
        val stage = File(activity.cacheDir, "editor-stage.$ext")
        runCatching {
            stage.outputStream().use {
                check(draw(src).compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 92, it))
            }
            // Uri file:// mengikuti folder pustaka; berbagi lintas aplikasi perlu FileProvider.
            engine.commit(stage, VailsFiles.convertedDir(activity), "edit.$ext", if (png) "image/png" else "image/jpeg", sink)
        }.onSuccess { say("tersimpan: ${it.title}") }.onFailure { say("ekspor gagal, sumber tetap utuh") }
        stage.delete()
    }

    private fun snapshot(): String = engine.state.let { s ->
        JSONObject().put("uri", source?.toString() ?: "").put("tier", tier.name)
            .put("exposure", s.exposure.toDouble()).put("contrast", s.contrast.toDouble()).put("saturation", s.saturation.toDouble())
            .put("overlay", s.overlay).put("blend", s.blend).put("opacity", s.opacity.toDouble()).put("lut", s.lut).put("in", s.inMs).put("out", s.outMs).put("filter", s.filter).put("vignette", s.vignette).put("track2", s.track2).put("t2vol", s.track2Volume.toDouble()).put("t2off", s.track2OffsetMs).put("mask", s.mask).put("crop", s.crop).put("rotation", s.rotation).put("grade", s.grade)
            .put("keys", JSONArray(s.exposureKeys.map { JSONArray().put(it.timeMs).put(it.value.toDouble()).put(it.ease) }))
            .toString()
    }

    private fun restore(text: String) {
        val j = JSONObject(text)
        val k = j.getJSONArray("keys")
        engine.reset(EditState(
            j.getDouble("exposure").toFloat(), j.getDouble("contrast").toFloat(), j.getDouble("saturation").toFloat(),
            j.getString("filter"), j.getBoolean("vignette"), j.optString("crop", "none").let { if (it == "true") "1:1" else it }, j.getString("grade"),
            List(k.length()) { i -> k.getJSONArray(i).let { Keyframe(it.getLong(0), it.getDouble(1).toFloat(), it.getBoolean(2)) } },
            j.optString("lut"), j.optLong("in"), j.optLong("out"),
            j.optString("overlay"), j.optString("blend", "normal"), j.optDouble("opacity", .5).toFloat(), j.optInt("rotation"), j.optString("mask", "none"),
            j.optString("track2"), j.optDouble("t2vol", .5).toFloat(), j.optLong("t2off"),
        ))
        EditorTier.values().firstOrNull { it.name == j.getString("tier") && it in tiers }?.let { tier = it }
        j.getString("uri").takeIf { it.isNotEmpty() }?.let { if (!load(Uri.parse(it))) say("foto sumber tidak terbaca") }
    }

    private fun saveProject() {
        runCatching {
            projectFile.parentFile!!.mkdirs()
            val tmp = File(projectFile.path + ".tmp")
            tmp.writeText(snapshot())
            check(tmp.renameTo(projectFile))
        }.onSuccess { say("proyek tersimpan") }.onFailure { say("gagal menyimpan proyek") }
    }

    override fun save(out: Bundle) = out.putString("project", snapshot())
    override fun start() {
        rebuild()
        EditorInbox.uri?.let { EditorInbox.uri = null; open(Uri.parse(it)) }
    }
    override fun stop() { video.pause() }
    override fun applyTheme() {}
    override fun close() { video.stopPlayback(); container.removeAllViews() }

    private companion object { const val REQ = 7301; const val REQ_LUT = 7302; const val REQ_OVERLAY = 7303; const val REQ_TRACK2 = 7304 }
}
