package com.vails.features.editor

import android.graphics.drawable.GradientDrawable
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
        ui.header(DockSpec.TOOLS.getOrElse(host.simpleTab) { "Trim" }, mediaActions(host))
        when (host.simpleTab) {
            0 -> {
                host.filters.select(s.filter)
                ui.section("Pilih filter") { ui.add(host.filters) }
            }
            1 -> {
                val signed = { v: Float -> "%+.2f".format(v) }
                val times = { v: Float -> "%.2f×".format(v) }
                ui.adjust("Terang", -.5f, .5f, s.exposure, 0f, signed, { host.preview(s.copy(exposure = it)) }) { host.edit(s.copy(exposure = it)) }
                ui.adjust("Kontras", 0f, 2f, s.contrast, 1f, times, { host.preview(s.copy(contrast = it)) }) { host.edit(s.copy(contrast = it)) }
                ui.adjust("Saturasi", 0f, 2f, s.saturation, 1f, times, { host.preview(s.copy(saturation = it)) }) { host.edit(s.copy(saturation = it)) }
            }
            2 -> {
                ui.section("Cepat") { ui.tiles(listOf(
                    Tile("Vignette", s.vignette) { host.edit(s.copy(vignette = !s.vignette)) },
                    Tile("Putar 90°", s.rotation != 0) { host.edit(s.copy(rotation = (s.rotation + 90) % 360)) },
                ), max = 2) }
                FxPanel.build(ui, host)
            }
            else -> {
                ui.section("Rasio crop") { ui.tiles(listOf("none", "1:1", "4:5", "16:9", "9:16").map { r ->
                    Tile(if (r == "none") "Utuh" else r, s.crop == r, ratio(ui, r)) { host.edit(s.copy(crop = r)) }
                }, minCellDp = 60, max = 5) }
                if (host.session.isTimed) ui.section("Durasi") { ui.trim(host) }
            }
        }
        if (host.session.isTimed) ui.text("Preview diam menampilkan warna/crop. Ekspor video yang diedit di-render (butuh FFmpeg); tanpa efek hanya dipotong.")
    }

    /** Bingkai seukuran rasio crop. */
    private fun ratio(ui: EditorUi, id: String) = GradientDrawable().apply {
        val (w, h) = when (id) { "1:1" -> 22 to 22; "4:5" -> 20 to 25; "16:9" -> 30 to 17; "9:16" -> 15 to 27; else -> 26 to 20 }
        setStroke(ui.dp(2), ThemeManager.current.colors.primary)
        cornerRadius = ui.dp(3).toFloat()
        setSize(ui.dp(w), ui.dp(h))
    }
}
