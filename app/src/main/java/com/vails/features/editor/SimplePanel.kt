package com.vails.features.editor

/** Isi dock tier Simple; tab alat (Filter, Adjust, Efek, Trim) ada di [EditorDock]. */
object SimplePanel {
    fun build(ui: EditorUi, host: EditorHost) {
        val s = host.session.engine.state
        when (host.simpleTab) {
            0 -> {
                host.filters.select(s.filter)
                ui.add(host.filters)
            }
            1 -> {
                val signed = { v: Float -> "%+.2f".format(v) }
                val times = { v: Float -> "%.2f×".format(v) }
                ui.compactSlider("Terang", -.5f, .5f, s.exposure, signed, { host.preview(s.copy(exposure = it)) }) { host.edit(s.copy(exposure = it)) }
                ui.compactSlider("Kontras", 0f, 2f, s.contrast, times, { host.preview(s.copy(contrast = it)) }) { host.edit(s.copy(contrast = it)) }
                ui.compactSlider("Saturasi", 0f, 2f, s.saturation, times, { host.preview(s.copy(saturation = it)) }) { host.edit(s.copy(saturation = it)) }
                ui.chips(Chip("Reset warna") { host.edit(s.copy(exposure = 0f, contrast = 1f, saturation = 1f)) })
            }
            2 -> {
                ui.chips(
                    Chip("Vignette", s.vignette) { host.edit(s.copy(vignette = !s.vignette)) },
                    Chip("Putar 90°", s.rotation != 0) { host.edit(s.copy(rotation = (s.rotation + 90) % 360)) },
                )
                FxPanel.build(ui, host)
            }
            else -> {
                ui.chips(listOf("none", "1:1", "4:5", "16:9", "9:16").map { r ->
                    Chip(if (r == "none") "Utuh" else r, s.crop == r) { host.edit(s.copy(crop = r)) }
                })
                ui.trim(host)
            }
        }
        if (host.session.isTimed) ui.text("Preview diam menampilkan warna/crop. Ekspor video yang diedit di-render (butuh FFmpeg); tanpa efek hanya dipotong.")
    }
}
