package com.vails.features.art

import android.app.Activity
import android.content.Intent
import android.graphics.*
import android.net.Uri
import android.os.Bundle
import android.view.*
import android.widget.*
import com.vails.contract.*
import com.vails.core.theme.ThemeManager
import com.vails.core.ui.VailsSheet
import java.io.File
import java.util.UUID

/** Layar kanvas Sketch: bar atas ringkas, kanvas, ukuran/opacity, dock alat. */
class ArtActivity : Activity() {
    override fun attachBaseContext(base: android.content.Context) =
        super.attachBaseContext(com.vails.core.ui.AppTools.scaled(base))

    private enum class Tool(val label: String) { BRUSH("Brush"), ERASER("Hapus"), FILL("Isi"), PICK("Pipet"), MOVE("Geser"), LINE("Garis"), RECT("Kotak"), OVAL("Oval") }

    private lateinit var engine: ArtEngine
    private lateinit var canvas: Board
    private lateinit var info: TextView
    private val dock = ArrayList<TextView>()
    private var tool = Tool.BRUSH
    private var color = Color.BLACK
    private var size = 8
    private var ink = 100
    private val autosave get() = File(filesDir, "art").apply { mkdirs() }.resolve("last.vailsart")
    private val tick = object : Runnable {
        override fun run() { save(); info.postDelayed(this, 30_000) }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun button(label: String, click: () -> Unit) = TextView(this).apply {
        text = label; textSize = 13f; gravity = Gravity.CENTER; minWidth = dp(44)
        setPadding(dp(8), 0, dp(8), 0)
        setTextColor(ThemeManager.current.chipTextColors())
        background = ThemeManager.current.navItem()
        setOnClickListener { click() }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val c = ThemeManager.current.colors
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(c.surface); fitsSystemWindows = true }
        val top = LinearLayout(this)
        top.addView(button("‹ Kembali") { finish() }, -2, -1)
        top.addView(button("Undo") { engine.undo(); refresh() }, -2, -1)
        top.addView(button("Redo") { engine.redo(); refresh() }, -2, -1)
        info = TextView(this).apply { gravity = Gravity.CENTER; textSize = 11f; setTextColor(c.muted) }
        top.addView(info, LinearLayout.LayoutParams(0, -1, 1f))
        top.addView(button("Layer") { layerSheet() }, -2, -1)
        top.addView(button("Ekspor") { exportSheet() }, -2, -1)
        root.addView(top, -1, dp(52))
        canvas = Board()
        root.addView(canvas, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(slider("Ukuran", 100, size) { size = it })
        root.addView(slider("Opacity", 100, ink) { ink = it })
        val bottom = LinearLayout(this)
        Tool.values().forEach { t ->
            val b = button(t.label) { tool = t; refresh() }
            dock.add(b); bottom.addView(b, LinearLayout.LayoutParams(dp(60), -1))
        }
        bottom.addView(button("● Warna") { colorSheet() }.also { dock.add(it) }, LinearLayout.LayoutParams(dp(76), -1))
        root.addView(HorizontalScrollView(this).apply { addView(bottom, -2, -1) }, -1, dp(56))
        setContentView(root)
        open(state == null)
        info.postDelayed(tick, 30_000)
    }

    private fun slider(label: String, max: Int, value: Int, set: (Int) -> Unit) = LinearLayout(this).apply {
        setPadding(dp(12), 0, dp(12), 0)
        gravity = Gravity.CENTER_VERTICAL
        addView(TextView(context).apply { text = label; textSize = 11f; setTextColor(ThemeManager.current.colors.onBackground) }, dp(56), -2)
        addView(SeekBar(context).apply {
            this.max = max; progress = value
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, v: Int, user: Boolean) { set(maxOf(1, v)) }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
        }, LinearLayout.LayoutParams(0, dp(32), 1f))
    }

    /** Urutan: URI anotasi, ukuran baru, proyek terakhir, kanvas default. Rotasi selalu melanjutkan. */
    private fun open(first: Boolean) {
        val uri = intent.data.takeIf { first }
        val w = intent.getIntExtra("w", 0).takeIf { first } ?: 0
        val h = intent.getIntExtra("h", 0).takeIf { first } ?: 0
        engine = try {
            when {
                uri != null -> fromImage(uri)
                w > 0 && h > 0 -> ArtEngine(minOf(w, ArtEngine.MAX_SIDE), minOf(h, ArtEngine.MAX_SIDE))
                autosave.exists() -> ArtProject.load(autosave, cacheDir)
                else -> ArtEngine(1080, 1350)
            }
        } catch (e: Exception) {
            // Autosave rusak disisihkan, tidak ditimpa diam-diam.
            if (uri == null && autosave.exists()) autosave.renameTo(File(autosave.path + ".rusak"))
            ArtEngine(1080, 1350)
        }
        canvas.reset()
        refresh()
    }

    private fun fromImage(uri: Uri): ArtEngine {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        o.inSampleSize = 1
        while (maxOf(o.outWidth, o.outHeight) / o.inSampleSize > ArtEngine.MAX_SIDE) o.inSampleSize *= 2
        o.inJustDecodeBounds = false
        val b = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) } ?: error("Gambar tidak terbaca")
        val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        return ArtEngine(b.width, b.height, listOf(Layer("Gambar", px), Layer("Anotasi", IntArray(px.size))))
    }

    private fun refresh() {
        dock.forEachIndexed { i, v -> v.isSelected = i == tool.ordinal }
        dock.last().setTextColor(color)
        info.text = "${engine.w}×${engine.h} · ${(canvas.zoom * 100).toInt()}%"
        canvas.redraw()
    }

    private fun save() {
        if (!engine.dirty) return
        try { ArtProject.save(engine, autosave); engine.dirty = false } catch (e: Exception) { info.text = "Autosave gagal" }
    }

    override fun onPause() { save(); super.onPause() }
    override fun onDestroy() { info.removeCallbacks(tick); super.onDestroy() }

    private fun colorSheet() {
        val s = VailsSheet(this, "Warna")
        listOf("Hitam" to Color.BLACK, "Putih" to Color.WHITE, "Merah" to 0xFFE5484D.toInt(), "Kuning" to 0xFFF5C542.toInt(),
            "Hijau" to 0xFF30A46C.toInt(), "Biru" to 0xFF3E7BFA.toInt(), "Ungu" to 0xFF8E5CF7.toInt()).forEach { (name, value) ->
            s.button("● $name") { color = value; refresh() }.setTextColor(value)
        }
        s.button("Warna lain (kode HEX)…") {
            com.vails.core.ui.VailsInputSheet(this, "Warna")
                .field("Kode HEX, contoh #FF8800", "#%06X".format(color and 0xFFFFFF), 1)
                .show { values ->
                    val text = values[0].trim().let { if (it.startsWith("#")) it else "#$it" }
                    val parsed = if (text.length == 7) runCatching { Color.parseColor(text) }.getOrNull() else null
                    if (parsed != null) { color = parsed; refresh() }
                    if (parsed == null) "Kode tidak valid" else null
                }
        }
        s.show()
    }

    private fun layerSheet() {
        val s = VailsSheet(this, "Layer")
        engine.layers.indices.reversed().forEach { i ->
            val l = engine.layers[i]
            s.button((if (i == engine.active) "▶ " else "") + "${l.name} · ${if (l.visible) "tampil" else "sembunyi"} · ${(l.opacity * 100).toInt()}% · ${l.blend}") {
                engine.active = i; layerSheet()
            }
        }
        fun act(label: String, f: () -> Unit) = s.button(label) { f(); refresh(); layerSheet() }
        act("+ Tambah layer") { engine.add() }
        act("Hapus layer") { engine.remove() }
        act("Gandakan layer") { engine.duplicate() }
        act("Satukan ke bawah") { engine.mergeDown() }
        act("Kosongkan layer") { engine.clear() }
        s.button("Ganti nama layer") {
            com.vails.core.ui.VailsInputSheet(this, "Nama layer").field("Nama", engine.layers[engine.active].name, 1)
                .show { values ->
                    val name = values[0].trim()
                    if (name.isNotEmpty()) engine.change { it.copy(name = name) }
                    null
                }
        }
        s.button("Tambah gambar sebagai layer") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE), 2)
        }
        act("Naikkan") { engine.move(1) }
        act("Turunkan") { engine.move(-1) }
        act("Tampil/sembunyi") { engine.change { it.copy(visible = !it.visible) } }
        act("Opacity −25%") { engine.change { it.copy(opacity = if (it.opacity <= .25f) 1f else it.opacity - .25f) } }
        act("Ganti blend") { engine.change { it.copy(blend = Blend.values()[(it.blend.ordinal + 1) % 4]) } }
        s.show()
    }

    private fun exportSheet() {
        val s = VailsSheet(this, "Ekspor & kanvas")
        s.button("Kanvas ukuran bebas…") {
            com.vails.core.ui.VailsInputSheet(this, "Kanvas baru").field("Lebar x tinggi, contoh 1200x1600", "1200x1600", 1)
                .show { values ->
                    val n = values[0].lowercase().split("x", "×").mapNotNull { it.trim().toIntOrNull() }
                    val valid = n.size == 2 && n.all { it in 16..ArtEngine.MAX_SIDE }
                    if (valid) { save(); engine = ArtEngine(n[0], n[1]); engine.dirty = true; canvas.reset(); refresh() }
                    if (valid) null else "Tiap sisi 16 sampai ${ArtEngine.MAX_SIDE}"
                }
        }
        s.button("Ekspor PNG (transparan)") { export(true) }
        s.button("Ekspor JPG") { export(false) }
        s.button("Simpan proyek .vailsart") {
            val file = File(VailsFiles.exportDir(this), "art-${System.currentTimeMillis()}.vailsart")
            info.text = try { file.parentFile?.mkdirs(); ArtProject.save(engine, file); "Tersimpan: ${file.name}" } catch (e: Exception) { "Gagal menyimpan" }
        }
        s.button("Buka proyek .vailsart") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE), 1)
        }
        listOf(1080 to 1080, 1080 to 1920, 1920 to 1080).forEach { (w, h) ->
            s.button("Kanvas baru $w×$h") { save(); engine = ArtEngine(w, h); engine.dirty = true; canvas.reset(); refresh() }
        }
        s.show()
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        val uri = data?.data ?: return
        if (result != RESULT_OK) return
        if (request == 2) return addImage(uri)
        if (request != 1) return
        try {
            val tmp = File(cacheDir, "open.vailsart")
            var total = 0L
            contentResolver.openInputStream(uri)!!.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(65536)
                    while (true) {
                        val n = input.read(buf); if (n < 0) break
                        total += n; check(total <= 200L * 1024 * 1024)
                        out.write(buf, 0, n)
                    }
                }
            }
            val loaded = ArtProject.load(tmp, cacheDir)
            save(); engine = loaded; engine.dirty = true; canvas.reset(); refresh()
        } catch (e: Exception) { info.text = "Proyek ditolak atau rusak" }
    }

    /** Gambar dipaskan ke tengah kanvas sebagai layer baru. */
    private fun addImage(uri: Uri) {
        try {
            val source = fromImage(uri)
            val image = Bitmap.createBitmap(source.layers[0].px, source.w, source.h, Bitmap.Config.ARGB_8888)
            val target = Bitmap.createBitmap(engine.w, engine.h, Bitmap.Config.ARGB_8888)
            val k = minOf(engine.w.toFloat() / source.w, engine.h.toFloat() / source.h)
            val left = (engine.w - source.w * k) / 2
            val top = (engine.h - source.h * k) / 2
            Canvas(target).drawBitmap(image, null, RectF(left, top, left + source.w * k, top + source.h * k), Paint(Paint.FILTER_BITMAP_FLAG))
            engine.addImage(IntArray(engine.w * engine.h).also { target.getPixels(it, 0, engine.w, 0, 0, engine.w, engine.h) })
            refresh()
        } catch (e: Exception) { info.text = "Gambar tidak terbaca" }
    }

    /** Tulis ke berkas sementara lalu ganti nama; baru didaftarkan ke AssetIndex bila utuh. */
    private fun export(png: Boolean) {
        val w = engine.w; val h = engine.h
        val px = IntArray(w * h) { engine.pixel(it, if (png) 0 else -1) }
        info.text = "Mengekspor…"
        Thread {
            val done = try {
                val ext = if (png) "png" else "jpg"
                val file = File(VailsFiles.exportDir(this), "art-${System.currentTimeMillis()}.$ext").apply { parentFile?.mkdirs() }
                val tmp = File(file.path + ".tmp")
                val bitmap = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
                tmp.outputStream().use { check(bitmap.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 95, it)) }
                check(tmp.renameTo(file))
                val uri = VailsFiles.uriFor(this, file)
                ModuleRouter.defaultAssetSink?.add(MediaAsset(UUID.randomUUID().toString(), uri.toString(),
                    if (png) "image/png" else "image/jpeg", AssetKind.PHOTO, file.name,
                    sizeBytes = file.length(), capturedAt = System.currentTimeMillis()))
                uri to if (png) "image/png" else "image/jpeg"
            } catch (e: Exception) { null }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                info.text = if (done == null) "Ekspor gagal" else "Tersimpan di pustaka"
                if (done != null) VailsSheet(this, "Ekspor selesai").apply {
                    button("Bagikan") {
                        val send = Intent(Intent.ACTION_SEND).setType(done.second).putExtra(Intent.EXTRA_STREAM, done.first)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        send.clipData = android.content.ClipData.newRawUri("art", done.first)
                        startActivity(Intent.createChooser(send, "Bagikan"))
                    }
                    button("Buka di aplikasi lain") {
                        startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(done.first, done.second)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Buka"))
                    }
                }.show()
            }
        }.start()
    }

    private inner class Board : View(this@ArtActivity) {
        private var bitmap: Bitmap? = null
        private val view = Matrix()
        private val inverse = Matrix()
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        var zoom = 1f; private set
        private var lastX = 0f
        private var lastY = 0f
        private var drawing = false
        private var gesture = false
        private var startX = 0f
        private var startY = 0f
        private var midX = 0f
        private var midY = 0f
        private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                val next = (zoom * d.scaleFactor).coerceIn(.1f, 8f)
                view.postScale(next / zoom, next / zoom, d.focusX, d.focusY)
                zoom = next; invalidate()
                return true
            }
        })

        fun reset() { bitmap = Bitmap.createBitmap(engine.w, engine.h, Bitmap.Config.ARGB_8888); fit(); redraw() }
        private fun fit() {
            if (width == 0) return
            zoom = minOf(width.toFloat() / engine.w, height.toFloat() / engine.h) * .94f
            view.setScale(zoom, zoom)
            view.postTranslate((width - engine.w * zoom) / 2, (height - engine.h * zoom) / 2)
        }
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { fit(); invalidate() }

        /** Ratakan ulang hanya daerah yang diminta. */
        fun redraw(area: Rect = Rect(0, 0, engine.w, engine.h)) {
            if (!area.intersect(0, 0, engine.w, engine.h)) return
            val rw = area.width()
            val px = IntArray(rw * area.height()) { engine.pixel((area.top + it / rw) * engine.w + area.left + it % rw) }
            bitmap?.setPixels(px, 0, rw, area.left, area.top, rw, area.height())
            invalidate()
        }
        override fun onDraw(c: Canvas) {
            c.drawColor(ThemeManager.current.colors.surfaceHigh)
            bitmap?.let { c.drawBitmap(it, view, paint) }
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            // Dua jari selalu zoom/geser, apa pun alatnya; goresan yang sedang berjalan dibatalkan.
            pinch.onTouchEvent(e)
            if (e.actionMasked == MotionEvent.ACTION_DOWN) gesture = false
            if (e.pointerCount > 1) {
                val cx = (e.getX(0) + e.getX(1)) / 2
                val cy = (e.getY(0) + e.getY(1)) / 2
                if (drawing) { engine.cancel(); drawing = false; redraw() }
                if (gesture && e.actionMasked == MotionEvent.ACTION_MOVE) { view.postTranslate(cx - midX, cy - midY); invalidate() }
                gesture = e.actionMasked != MotionEvent.ACTION_POINTER_UP
                midX = cx; midY = cy
                return true
            }
            if (gesture && e.actionMasked != MotionEvent.ACTION_DOWN) return true
            view.invert(inverse)
            val p = floatArrayOf(e.x, e.y).also { inverse.mapPoints(it) }
            val x = p[0]; val y = p[1]
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastX = if (tool == Tool.MOVE) e.x else x
                    lastY = if (tool == Tool.MOVE) e.y else y
                    val inside = x >= 0 && y >= 0 && x < engine.w && y < engine.h
                    when (tool) {
                        Tool.BRUSH, Tool.ERASER -> { engine.begin(); drawing = true; line(x, y) }
                        Tool.FILL -> {}
                        Tool.LINE, Tool.RECT, Tool.OVAL -> { engine.begin(); drawing = true; startX = x; startY = y }
                        Tool.PICK -> if (inside) { color = engine.pixel(y.toInt() * engine.w + x.toInt(), -1); refresh() }
                        Tool.MOVE -> {}
                    }
                }
                MotionEvent.ACTION_MOVE ->
                    if (tool == Tool.MOVE) {
                        if (!pinch.isInProgress && e.pointerCount == 1) { view.postTranslate(e.x - lastX, e.y - lastY); invalidate() }
                        lastX = e.x; lastY = e.y
                    } else if (drawing && tool >= Tool.LINE) shape(x, y)
                    else if (drawing) line(lastX + (x - lastX) * .65f, lastY + (y - lastY) * .65f) // stabilizer
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (tool == Tool.FILL && e.actionMasked == MotionEvent.ACTION_UP && x >= 0 && y >= 0 && x < engine.w && y < engine.h) {
                        engine.fill(x.toInt(), y.toInt(), ArtEngine.withAlpha(color, ink * 255 / 100)); redraw()
                    }
                    if (drawing) { engine.end(); drawing = false }
                    info.text = "${engine.w}×${engine.h} · ${(zoom * 100).toInt()}%"
                }
            }
            return true
        }
        /** Bentuk digambar ulang dari awal tiap gerakan jari. */
        private fun shape(x: Float, y: Float) {
            engine.restore()
            val points = when (tool) {
                Tool.LINE -> listOf(startX to startY, x to y)
                Tool.RECT -> listOf(startX to startY, x to startY, x to y, startX to y, startX to startY)
                else -> List(73) {
                    val a = it * Math.PI / 36
                    ((startX + x) / 2 + (x - startX) / 2 * Math.cos(a).toFloat()) to
                        ((startY + y) / 2 + (y - startY) / 2 * Math.sin(a).toFloat())
                }
            }
            points.zipWithNext().forEach { (a, b) ->
                engine.stroke(a.first, a.second, b.first, b.second, size / 2f + .5f, color, ink / 100f, false)
            }
            redraw()
        }

        private fun line(x: Float, y: Float) {
            val r = size / 2f + .5f
            engine.stroke(lastX, lastY, x, y, r, color, ink / 100f, tool == Tool.ERASER)
            redraw(Rect((minOf(lastX, x) - r - 2).toInt(), (minOf(lastY, y) - r - 2).toInt(), (maxOf(lastX, x) + r + 3).toInt(), (maxOf(lastY, y) + r + 3).toInt()))
            lastX = x; lastY = y
        }
    }
}
