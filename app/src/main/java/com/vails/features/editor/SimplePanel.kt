package com.vails.features.editor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.Editable
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextWatcher
import android.widget.EditText
import java.io.File
import com.vails.core.R
import com.vails.core.theme.ThemeManager

/** Isi dock tier Simple; tab alat (Filter, Adjust, Efek, Trim) ada di [EditorDock]. */
object SimplePanel {
    /** Tombol Buka Media dan Reset; dipakai Simple dan Timeline. */
    fun mediaActions(host: EditorHost) = listOf(
        HeaderAction(R.drawable.ic_folder_open, "Buka Media") { host.pick(Pick.MEDIA) },
        // Reset = satu langkah edit biasa, jadi bisa di-Undo.
        HeaderAction(R.drawable.ic_reset, "Reset semua edit", host.session.engine.state != EditState()) { host.edit(EditState()) },
    )

    fun build(ui: EditorUi, host: EditorHost) {
        val s = host.session.engine.state
        ui.header(DockSpec.TOOLS.getOrElse(host.simpleTab) { "Potong" }, mediaActions(host))
        when (host.simpleTab) {
            0 -> {
                ui.section("Rasio") { ui.tiles(listOf("none", "1:1", "4:5", "16:9", "9:16").map { r ->
                    Tile(if (r == "none") "Utuh" else r, s.crop == r, ratio(ui, r)) { host.edit(s.copy(crop = r)) }
                }, minCellDp = 60, max = 5) }
                ui.chips(Chip("Putar 90°", s.rotation != 0) { host.edit(s.copy(rotation = (s.rotation + 90) % 360)) })
                if (host.session.isTimed) ui.section("Durasi") { ui.trim(host) }
            }
            1 -> {
                host.filters.select(s.filter)
                ui.section("Pilih filter") { ui.add(host.filters) }
            }
            2 -> {
                val signed = { v: Float -> "%+.2f".format(v) }
                val times = { v: Float -> "%.2f×".format(v) }
                ui.adjust("Terang", -.5f, .5f, s.exposure, 0f, signed, { host.preview(s.copy(exposure = it)) }) { host.edit(s.copy(exposure = it)) }
                ui.adjust("Kontras", 0f, 2f, s.contrast, 1f, times, { host.preview(s.copy(contrast = it)) }) { host.edit(s.copy(contrast = it)) }
                ui.adjust("Saturasi", 0f, 2f, s.saturation, 1f, times, { host.preview(s.copy(saturation = it)) }) { host.edit(s.copy(saturation = it)) }
                ui.chips(Chip("Vignette", s.vignette) { host.edit(s.copy(vignette = !s.vignette)) })
            }
            3 -> overlay(ui, host)
            4 -> text(ui, host)
            else -> music(ui, host)
        }
        if (host.session.isTimed) ui.text("Preview diam menampilkan warna/crop. Ekspor video yang diedit di-render (butuh FFmpeg); tanpa efek hanya dipotong.")
    }

    /** Overlay bisa ditumpuk; CC dipilih satu. Keduanya memakai stack efek biasa, jadi ikut terender. */
    private fun overlay(ui: EditorUi, host: EditorHost) {
        if (host.session.isTimed && !host.session.hasVideo) return
        val s = host.session.engine.state
        fun put(next: List<Fx>) {
            if (next.size > FxStack.MAX) host.say("stack penuh") else host.edit(s.copy(fx = next))
        }
        ui.section("Overlay") { ui.tiles(OVERLAYS.map { (type, label) ->
            val on = s.fx.any { it.type == type }
            Tile(label, on) { put(if (on) s.fx.filter { it.type != type } else s.fx + Fx(type)) }
        }) }
        val ccTypes = LOOKS.map { it.second.type }.toSet()
        val rest = s.fx.filter { it.type !in ccTypes }
        ui.section("CC (warna)") {
            ui.tiles(listOf(Tile("Asli", rest.size == s.fx.size) { put(rest) }) + LOOKS.map { (label, look) ->
                Tile(label, s.fx.any { it.type == look.type && it.params == look.params }) { put(rest + look) }
            })
        }
        val shown = OVERLAYS.map { it.first }.toSet() + ccTypes
        s.fx.forEachIndexed { i, fx ->
            // Efek berkeyframe diatur di Timeline agar keyframe tidak tertimpa.
            if (fx.type !in shown || fx.keys.isNotEmpty()) return@forEachIndexed
            fun next(v: Float) = FxStack.replace(s, i, fx.copy(amount = v))
            ui.adjust("Kekuatan ${fx.label}", 0f, 1f, fx.amount, Fx(fx.type).amount, { "${(it * 100).toInt()}%" },
                { host.preview(next(it)) }) { host.edit(next(it)) }
        }
    }

    private var draft = ""
    private var position = "bawah"
    private var color = Color.WHITE

    private fun text(ui: EditorUi, host: EditorHost) {
        if (host.session.isTimed && !host.session.hasVideo) return
        val s = host.session.engine.state
        val has = OverlayLayer.textPosition(s.overlay) != null
        val input = EditText(ui.context).apply {
            hint = "Tulis teks"; setText(draft); maxLines = 3
            tag = "vt:input"
            setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(e: Editable) { draft = e.toString() }
                override fun beforeTextChanged(c: CharSequence?, a: Int, b: Int, d: Int) = Unit
                override fun onTextChanged(c: CharSequence?, a: Int, b: Int, d: Int) = Unit
            })
        }
        ThemeManager.current.apply(input)
        ui.add(input)
        ui.text("Posisi")
        ui.bar(listOf("atas" to "Atas", "tengah" to "Tengah", "bawah" to "Bawah").map { (id, name) ->
            Chip(name, position == id) { position = id; host.rebuild() }
        }, "vt:seg")
        ui.text("Warna")
        ui.wrap(listOf("Putih" to Color.WHITE, "Hitam" to Color.BLACK, "Kuning" to Color.YELLOW, "Merah" to Color.RED).map { (name, c) ->
            Chip(name, color == c) { color = c; host.rebuild() }
        })
        ui.chips(listOf(Chip(if (has) "Perbarui teks" else "Pasang teks") {
            if (draft.isBlank()) host.say("teks masih kosong")
            else runCatching { render(ui) }
                .onSuccess { host.edit(s.copy(overlay = it, opacity = 1f)) }
                .onFailure { host.say("teks gagal dibuat") }
        }) + if (has) listOf(Chip("Hapus teks") { host.edit(s.copy(overlay = "", opacity = EditState().opacity)) }) else emptyList())
        if (s.overlay.isNotEmpty() && !has) ui.text("Memasang teks akan mengganti overlay gambar.")
    }

    /** Teks digambar jadi PNG transparan, lalu dipakai sebagai lapisan overlay. */
    private fun render(ui: EditorUi): String {
        val width = 1440
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 110f; this.color = SimplePanel.color; isFakeBoldText = true
            setShadowLayer(8f, 0f, 4f, if (SimplePanel.color == Color.BLACK) Color.WHITE else Color.BLACK)
        }
        val layout = StaticLayout.Builder.obtain(draft, 0, draft.length, paint, width - 80)
            .setAlignment(Layout.Alignment.ALIGN_CENTER).build()
        val bitmap = Bitmap.createBitmap(width, layout.height + 32, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply { translate(40f, 16f); layout.draw(this) }
        val file = File(ui.context.filesDir, "teks_${position}_${System.currentTimeMillis()}.png")
        file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
        return Uri.fromFile(file).toString()
    }

    private fun music(ui: EditorUi, host: EditorHost) {
        val s = host.session.engine.state
        if (!host.session.isTimed) return ui.text("Musik hanya untuk video.").let { }
        val has = s.track2.isNotEmpty()
        ui.chips(listOf(Chip(if (has) "Ganti musik" else "Pilih musik") { host.pick(Pick.TRACK2) }) +
            if (has) listOf(Chip("Hapus musik") { host.edit(s.copy(track2 = "")) }) else emptyList())
        if (has) ui.compactSlider("Volume musik", 0f, 1f, s.track2Volume, { "${(it * 100).toInt()}%" }) {
            host.edit(s.copy(track2Volume = it))
        }
    }

    private val OVERLAYS = listOf(
        "vhs" to "VHS", "scanline" to "Garis Scan", "crt" to "TV Tabung", "grain" to "Grain",
        "dust" to "Debu Film", "noise" to "Noise", "lightleak" to "Bocor Cahaya", "filmburn" to "Film Burn",
        "rgbsplit" to "Glitch RGB", "letterbox" to "Bar Sinema",
    )

    private val LOOKS = listOf(
        "Hangat" to Fx("temperature"),
        "Dingin" to Fx("temperature", params = mapOf("temp" to ParamValue(-.35f))),
        "Sinema" to Fx("tealorange"),
        "Bleach" to Fx("bleach"),
        "Retro" to Fx("splittone"),
    )

    /** Bingkai seukuran rasio crop. */
    private fun ratio(ui: EditorUi, id: String) = GradientDrawable().apply {
        val (w, h) = when (id) { "1:1" -> 22 to 22; "4:5" -> 20 to 25; "16:9" -> 30 to 17; "9:16" -> 15 to 27; else -> 26 to 20 }
        setStroke(ui.dp(2), ThemeManager.current.colors.primary)
        cornerRadius = ui.dp(3).toFloat()
        setSize(ui.dp(w), ui.dp(h))
    }
}
