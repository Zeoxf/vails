package com.vails.features.editor

import android.app.Activity
import android.content.Intent
import android.graphics.*
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.widget.*
import com.vails.contract.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** UI bertingkat di atas satu [EditorEngine]; ganti tier tidak membuang proyek. */
class EditorStage(private val activity: Activity, private val container: ViewGroup) : EmbeddedStage {
    private val engine = EditorEngine()
    private var tiers = EditorCapabilities.effectiveTiers(EditorTier.values().map { it.name })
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
    private val panel = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val projectFile get() = File(activity.filesDir, "editor/project.json")

    override fun create(intent: Intent?, state: Bundle?) {
        intent?.getStringExtra(EditorCapabilities.PARAM_TIERS)?.let { tiers = EditorCapabilities.effectiveTiers(it.split(",")) }
        val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 8, 24, 24) }
        root.addView(status)
        root.addView(preview, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(ScrollView(activity).apply { addView(panel) }, LinearLayout.LayoutParams(-1, 0, 1f))
        container.addView(root)
        state?.getString("project")?.let { restore(it) }
        rebuild()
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
        val s = { engine.state }
        row("Buka media" to ::pick, "Undo" to { engine.undo(); render() }, "Redo" to { engine.redo(); render() }, "Ekspor" to ::export)
        row(*tiers.map { t -> t.label to { tier = t; rebuild() } }.toTypedArray())
        when (tier) {
            EditorTier.SIMPLE -> {
                row("Filter: Asli" to { edit(s().copy(filter = "none")) }, "Mono" to { edit(s().copy(filter = "mono")) }, "Fade" to { edit(s().copy(filter = "fade")) })
                row("Terang +" to { edit(s().copy(exposure = s().exposure + .05f)) }, "Terang −" to { edit(s().copy(exposure = s().exposure - .05f)) },
                    "Kontras +" to { edit(s().copy(contrast = s().contrast + .1f)) }, "Saturasi +" to { edit(s().copy(saturation = s().saturation + .1f)) })
                row("Efek: Vignette" to { edit(s().copy(vignette = !s().vignette)) }, "Crop 1:1" to { edit(s().copy(cropSquare = !s().cropSquare)) })
            }
            EditorTier.TIMELINE -> {
                panel.addView(TextView(activity).apply { text = "Ruler 0–10 dtk · track: Foto, Keyframe exposure" })
                panel.addView(SeekBar(activity).apply {
                    max = 10000; progress = timeMs.toInt()
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(b: SeekBar, p: Int, user: Boolean) { timeMs = p.toLong(); render() }
                        override fun onStartTrackingTouch(b: SeekBar) {}
                        override fun onStopTrackingTouch(b: SeekBar) {}
                    })
                })
                fun key(v: Float, ease: Boolean) = edit(s().copy(exposureKeys =
                    (s().exposureKeys.filter { it.timeMs != timeMs } + Keyframe(timeMs, v, ease)).sortedBy { it.timeMs }))
                row("◆ Linear +" to { key(s().exposureAt(timeMs) + .1f, false) }, "◆ Ease −" to { key(s().exposureAt(timeMs) - .1f, true) },
                    "Hapus ◆" to { edit(s().copy(exposureKeys = emptyList())) })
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
                row("Ekspor JPEG" to { png = false; export() }, "Ekspor PNG" to { png = true; export() })
            }
        }
        if (durationMs > 0) {
            trimBar("Awal", engine.state.inMs) { edit(s().copy(inMs = it)) }
            trimBar("Akhir", engine.state.outMs.takeIf { it > 0 } ?: durationMs) { edit(s().copy(outMs = it)) }
        }
        render()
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
        preview.setImageBitmap(if (bitmap == null) wave else bitmap?.let { b ->
            val k = minOf(1f, 720f / maxOf(b.width, b.height))
            draw(if (k < 1f) Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true) else b)
        })
        say(if (durationMs > 0) "video/audio: hanya trim yang diekspor" else if (bitmap == null) "buka media untuk mulai" else "%.1f dtk · %d keyframe".format(timeMs / 1000f, engine.state.exposureKeys.size))
    }

    private fun draw(src: Bitmap): Bitmap {
        val st = engine.state
        val side = minOf(src.width, src.height)
        val w = if (st.cropSquare) side else src.width
        val h = if (st.cropSquare) side else src.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(st.matrix(timeMs)) }
        c.drawBitmap(src, (w - src.width) / 2f, (h - src.height) / 2f, paint)
        lut(st.lut)?.let { l ->
            val px = IntArray(w * h)
            out.getPixels(px, 0, w, 0, 0, w, h)
            for (i in px.indices) px[i] = l.apply(px[i])
            out.setPixels(px, 0, w, 0, 0, w, h)
        }
        overlayBitmap(st.overlay)?.let { top ->
            c.drawBitmap(top, null, Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG).apply {
                alpha = (st.opacity * 255).toInt()
                xfermode = when (st.blend) {
                    "multiply" -> PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
                    "screen" -> PorterDuffXfermode(PorterDuff.Mode.SCREEN)
                    else -> null
                }
            })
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
    }.isSuccess

    override fun result(requestCode: Int, resultCode: Int, data: Intent?) {
        val uri = data?.data ?: return
        if (requestCode !in REQ..REQ_OVERLAY || resultCode != Activity.RESULT_OK) return
        runCatching { activity.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        if (requestCode == REQ_LUT) {
            if (lut(uri.toString()) != null) edit(engine.state.copy(lut = uri.toString())) else say("LUT .cube tidak valid")
        } else if (requestCode == REQ_OVERLAY) {
            if (overlayBitmap(uri.toString()) != null) edit(engine.state.copy(overlay = uri.toString())) else say("Overlay tidak bisa dibuka")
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
            .put("overlay", s.overlay).put("blend", s.blend).put("opacity", s.opacity.toDouble()).put("lut", s.lut).put("in", s.inMs).put("out", s.outMs).put("filter", s.filter).put("vignette", s.vignette).put("crop", s.cropSquare).put("grade", s.grade)
            .put("keys", JSONArray(s.exposureKeys.map { JSONArray().put(it.timeMs).put(it.value.toDouble()).put(it.ease) }))
            .toString()
    }

    private fun restore(text: String) {
        val j = JSONObject(text)
        val k = j.getJSONArray("keys")
        engine.reset(EditState(
            j.getDouble("exposure").toFloat(), j.getDouble("contrast").toFloat(), j.getDouble("saturation").toFloat(),
            j.getString("filter"), j.getBoolean("vignette"), j.getBoolean("crop"), j.getString("grade"),
            List(k.length()) { i -> k.getJSONArray(i).let { Keyframe(it.getLong(0), it.getDouble(1).toFloat(), it.getBoolean(2)) } },
            j.optString("lut"), j.optLong("in"), j.optLong("out"),
            j.optString("overlay"), j.optString("blend", "normal"), j.optDouble("opacity", .5).toFloat(),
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
        EditorInbox.uri?.let { EditorInbox.uri = null; open(Uri.parse(it)) }
    }
    override fun stop() {}
    override fun applyTheme() {}
    override fun close() { container.removeAllViews() }

    private companion object { const val REQ = 7301; const val REQ_LUT = 7302; const val REQ_OVERLAY = 7303 }
}
