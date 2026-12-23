package com.vails.features.editor.studio

import android.graphics.Bitmap
import android.net.Uri
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.vails.contract.EditorPresets
import com.vails.contract.ExportProfiles
import com.vails.contract.VailsFiles
import com.vails.features.editor.*

/** Isi inspector per section. Semua perubahan lewat [EditorHost.edit] agar Undo/Redo tetap utuh. */
object StudioPanel {
    // Thumbnail disimpan agar tidak dirender ulang tiap panel dibangun (tiap edit).
    private val thumbs = android.util.LruCache<String, Bitmap>(48)

    fun build(ui: EditorUi, host: EditorHost, section: StudioSection) = when (section) {
        StudioSection.COLOR -> color(ui, host)
        StudioSection.EFFECTS -> effects(ui, host)
        StudioSection.LAYERS -> layers(ui, host)
        StudioSection.AUDIO -> audio(ui, host)
        StudioSection.TOOLS -> tools(ui, host)
    }

    private fun color(ui: EditorUi, host: EditorHost) {
        val s = host.session.engine.state
        fun percent(v: Float) = "${(v * 100).toInt()}%"
        fun slider(label: String, min: Float, max: Float, value: Float, apply: (Float) -> EditState) =
            ui.compactSlider(label, min, max, value, ::percent, { host.preview(apply(it)) }) { host.edit(apply(it)) }
        ui.text("Basic adjustments", muted = false)
        slider("Exposure", -.5f, .5f, s.exposure) { s.copy(exposure = it) }
        slider("Contrast", .5f, 1.5f, s.contrast) { s.copy(contrast = it) }
        ui.text("Color adjustments", muted = false)
        slider("Saturation", 0f, 2f, s.saturation) { s.copy(saturation = it) }
        ui.chips(listOf("none" to "Netral", "warm" to "Warm", "cool" to "Cool")
            .map { (id, label) -> Chip(label, s.grade == id) { host.edit(s.copy(grade = id)) } })
        ui.text("LUT", muted = false)
        ui.text(if (s.lut.isEmpty()) "LUT: tidak aktif" else "LUT aktif: ${Uri.parse(s.lut).lastPathSegment?.substringAfterLast('/')}")
        ui.chips(listOf(Chip("Impor LUT .cube") { host.pick(Pick.LUT) }) +
            if (s.lut.isEmpty()) emptyList() else listOf(Chip("Lepas LUT") { host.edit(s.copy(lut = "")) }))
        ui.text("Color presets", muted = false)
        presets(ui, host)
        ui.text("HSL dan kurva warna belum tersedia.")
    }

    private fun presets(ui: EditorUi, host: EditorHost) {
        val s = host.session.engine.state
        val presets = EditorPresets.load(VailsFiles.packsDir(ui.context))
        if (presets.isEmpty()) { ui.text("Belum ada preset. Pasang paket preset editor lewat Paket."); return }
        val raw = host.session.thumbnailSource
        val source by lazy { raw?.let { b ->
            val k = 160f / maxOf(b.width, b.height)
            Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true)
        } }
        val screen = ui.context.resources.configuration
        val panelDp = if (screen.screenWidthDp > screen.screenHeightDp) screen.screenWidthDp * 4 / 9 else screen.screenWidthDp
        val columns = if (panelDp >= 360) 3 else 2
        presets.chunked(columns).forEach { part ->
            val row = LinearLayout(ui.context)
            part.forEach { p ->
                val next = s.copy(exposure = p.exposure, contrast = p.contrast, saturation = p.saturation,
                    filter = p.filter, grade = p.grade, vignette = p.vignette,
                    lut = p.lut?.let { Uri.fromFile(it).toString() } ?: "")
                val cell = LinearLayout(ui.context).apply {
                    orientation = LinearLayout.VERTICAL
                    tag = "vt:chip"
                    isSelected = next == s
                    setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4))
                    setOnClickListener { host.edit(next) }
                }
                raw?.let { frame ->
                    // Kunci: frame sumber + tampilan preset + posisi (keyframe bergantung waktu).
                    val look = next.copy(overlay = "")
                    val key = "${System.identityHashCode(frame)}/${host.session.timeMs}/${look.hashCode()}"
                    val thumb = thumbs.get(key) ?: source?.let { src ->
                        runCatching { host.session.renderer.render(src, look, host.session.timeMs) }.getOrNull()?.also { thumbs.put(key, it) }
                    }
                    cell.addView(ImageView(ui.context).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        setImageBitmap(thumb)
                    }, LinearLayout.LayoutParams(-1, ui.dp(56)))
                }
                cell.addView(TextView(ui.context).apply {
                    text = if (next == s) "${p.label} (aktif)" else p.label
                    tag = "vt:text"; textSize = 12f; maxLines = 1; gravity = Gravity.CENTER; minHeight = ui.dp(28)
                })
                row.addView(cell, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3)) })
            }
            repeat(columns - part.size) { row.addView(android.view.View(ui.context), LinearLayout.LayoutParams(0, 1, 1f)) }
            ui.add(row)
        }
    }

    private fun effects(ui: EditorUi, host: EditorHost) {
        val s = host.session.engine.state
        val saved = ui.context.getSharedPreferences("studio", android.content.Context.MODE_PRIVATE)
        val favorites = saved.getStringSet("favoriteEffects", emptySet()).orEmpty().toSet()

        ui.text("Effect stack", muted = false)
        val stack = EffectCatalog.stack(s)
        if (stack.isEmpty() && s.lut.isEmpty()) { if (s.fx.isEmpty()) ui.text("Belum ada efek aktif.") }
        else ui.chips(stack.map { e -> Chip("${e.label} ✕", true) { host.edit(e.toggle(s)) } } +
            if (s.lut.isEmpty()) emptyList() else listOf(Chip("LUT ✕", true) { host.edit(s.copy(lut = "")) }))

        FxPanel.build(ui, host)
        val history = saved.getString("recentEffects", "").orEmpty()
        fun choose(e: Effect) {
            if (!e.isOn(s)) saved.edit().putString("recentEffects", EffectCatalog.remember(history, e.id)).apply()
            host.edit(e.toggle(s))
        }
        val recent = EffectCatalog.recent(history)
        if (recent.isNotEmpty()) {
            ui.text("Terakhir dipakai", muted = false)
            ui.chips(recent.map { e -> Chip(e.label, e.isOn(s)) { choose(e) } })
        }
        ui.text("Effect library", muted = false)
        val raw = host.session.thumbnailSource
        val source = raw?.let { b ->
            val k = 160f / maxOf(b.width, b.height)
            Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true)
        }
        EffectCatalog.sorted(favorites).chunked(2).forEach { part ->
            val row = LinearLayout(ui.context)
            part.forEach { e ->
                val cell = LinearLayout(ui.context).apply {
                    orientation = LinearLayout.VERTICAL
                    tag = "vt:chip"
                    isSelected = e.isOn(s)
                    setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4))
                    setOnClickListener { choose(e) }
                }
                // Pratinjau: hanya efek ini di atas bingkai asli.
                val look = e.toggle(EditState())
                if (raw != null && source != null) {
                    val key = "${System.identityHashCode(raw)}/${look.hashCode()}"
                    val thumb = thumbs.get(key) ?: runCatching { host.session.renderer.render(source, look, 0) }.getOrNull()?.also { thumbs.put(key, it) }
                    cell.addView(ImageView(ui.context).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        setImageBitmap(thumb)
                    }, LinearLayout.LayoutParams(-1, ui.dp(64)))
                }
                val line = LinearLayout(ui.context).apply { gravity = Gravity.CENTER_VERTICAL }
                line.addView(TextView(ui.context).apply {
                    text = "${e.label}\n${e.category.label} · Bawaan"
                    tag = "vt:text"; textSize = 12f
                }, LinearLayout.LayoutParams(0, -2, 1f))
                val favorite = e.id in favorites
                line.addView(TextView(ui.context).apply {
                    text = if (favorite) "★" else "☆"
                    tag = "vt:text"; textSize = 20f; gravity = Gravity.CENTER
                    contentDescription = if (favorite) "Hapus ${e.label} dari favorit" else "Jadikan ${e.label} favorit"
                    setOnClickListener {
                        saved.edit().putStringSet("favoriteEffects", if (favorite) favorites - e.id else favorites + e.id).apply()
                        host.rebuild()
                    }
                }, LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)))
                cell.addView(line)
                row.addView(cell, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3)) })
            }
            repeat(2 - part.size) { row.addView(android.view.View(ui.context), LinearLayout.LayoutParams(0, 1, 1f)) }
            ui.add(row)
        }
        ui.text("Belum tersedia: " + EffectCatalog.ALL.filterNot { it.available }.joinToString { it.label })
    }

    private fun tools(ui: EditorUi, host: EditorHost) {
        val s = host.session.engine.state
        ui.text("Transform", muted = false)
        ui.chips(Chip("Putar 90°", s.rotation != 0) { host.edit(s.copy(rotation = (s.rotation + 90) % 360)) })
        ui.chips(listOf("none", "1:1", "4:5", "16:9", "9:16").map { r ->
            Chip(if (r == "none") "Utuh" else r, s.crop == r) { host.edit(s.copy(crop = r)) }
        })
        ui.text("Keyframe", muted = false)
        ui.text("${s.exposureKeys.size + s.contrastKeys.size + s.saturationKeys.size} titik · atur di tab Timeline")
        export(ui, host)
    }

    private fun layers(ui: EditorUi, host: EditorHost) {
        val s = host.session.engine.state
        val has = s.overlay.isNotEmpty()
        // Opasitas sebelum disembunyikan disimpan agar bertahan setelah aplikasi ditutup.
        val saved = ui.context.getSharedPreferences("studio", android.content.Context.MODE_PRIVATE)
        ui.text("Layer", muted = false)
        ui.text("Dasar: media utama")
        ui.text(if (!has) "Overlay: belum ada (engine mendukung satu overlay)" else "Overlay: 1 foto" + if (s.opacity == 0f) " (tersembunyi)" else "")
        ui.chips(Chip(if (has) "Ganti overlay" else "Tambah overlay") { host.pick(Pick.OVERLAY) })
        if (!has) return
        ui.chips(
            Chip(if (s.opacity == 0f) "Tampilkan" else "Sembunyikan") {
                if (s.opacity > 0f) saved.edit().putFloat("opacity", s.opacity).apply()
                host.edit(s.copy(opacity = if (s.opacity == 0f) saved.getFloat("opacity", 1f) else 0f))
            },
            Chip("Hapus overlay") { host.edit(s.copy(overlay = "")) },
        )
        ui.text("Blend mode")
        ui.chips(listOf("normal" to "Normal", "multiply" to "Multiply", "screen" to "Screen")
            .map { (id, label) -> Chip(label, s.blend == id) { host.edit(s.copy(blend = id)) } })
        ui.text("Mask")
        ui.chips(listOf("none" to "Tanpa mask", "circle" to "Lingkaran", "left" to "Gradasi kiri", "top" to "Gradasi atas")
            .map { (id, label) -> Chip(label, s.mask == id) { host.edit(s.copy(mask = id)) } })
        ui.compactSlider("Opasitas", 0f, 1f, s.opacity, { "${(it * 100).toInt()}%" }, { host.preview(s.copy(opacity = it)) }) {
            host.edit(s.copy(opacity = it))
        }
    }

    private fun audio(ui: EditorUi, host: EditorHost) {
        val session = host.session
        if (!session.isTimed) { ui.text("Buka video atau audio untuk analisis dan mastering."); return }
        val meter = session.meter
        ui.text("Audio analyzer", muted = false)
        ui.text(meter?.let { "Peak %.1f dB · RMS %.1f dB".format(it.peakDb, it.rmsDb) } ?: "Level belum dianalisis")
        meter?.let { ui.view(MeterView(ui.context, it), 110) }
        ui.chips(Chip("Analisis level") { session.analyze { host.rebuild() } })
        val s = session.engine.state
        val has = s.track2.isNotEmpty()
        ui.text("Track audio 2", muted = false)
        ui.chips(listOf(Chip(if (has) "Ganti audio" else "Tambah audio") { host.pick(Pick.TRACK2) }) +
            if (has) listOf(Chip("Lepas audio") { host.edit(s.copy(track2 = "")) }) else emptyList())
        if (has) ui.compactSlider("Volume", 0f, 1f, s.track2Volume, { "${(it * 100).toInt()}%" }) { host.edit(s.copy(track2Volume = it)) }
        ui.text("Master WAV: puncak dinormalisasi ke -1 dBFS", muted = false)
        ui.chips(
            Chip("Master WAV") { session.master(0) },
            Chip("Master + fade 2 dtk") { session.master(2000) },
        )
        ui.text("Equalizer dan volume track utama belum tersedia.")
    }

    private fun export(ui: EditorUi, host: EditorHost) {
        val session = host.session
        val p = session.profile
        ui.text("Profil")
        ui.chips((ExportProfiles.ALL + EditorPresets.loadExportProfiles(VailsFiles.packsDir(ui.context)))
            .map { q -> Chip(q.label, p == q) { session.profile = q; host.rebuild() } })
        val video = session.hasVideo
        val audioOnly = session.isTimed && !video
        fun group(title: String, value: String) { ui.text(title, muted = false); ui.text(value) }
        val side = if (video) p.videoHeight else p.maxSide
        if (!audioOnly) {
            group("Resolusi", if (side == 0) "Asli" else if (video) "Tinggi maks. $side px" else "Sisi maks. $side px")
        }
        if (video) {
            group("Frame rate", "Ditentukan renderer")
            group("Bitrate", p.videoBitrate)
        } else if (!audioOnly) group("Kualitas", p.quality.toString())
        group("Format", if (video) "MP4 (render) / sesuai jalur ekspor" else if (audioOnly) "Sesuai jalur ekspor audio" else p.ext.uppercase())
        ui.text("Render", muted = false)
        if (video) ui.chips(Chip("Render video") { session.renderVideo() })
        else ui.text("Ketuk Ekspor di bar atas untuk menyimpan.")
    }
}
