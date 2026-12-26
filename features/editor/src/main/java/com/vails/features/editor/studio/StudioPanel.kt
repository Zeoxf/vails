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
    private val thumbs = android.util.LruCache<String, Bitmap>(128)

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
        ui.section("Dasar") {
        slider("Exposure", -.5f, .5f, s.exposure) { s.copy(exposure = it) }
        slider("Contrast", .5f, 1.5f, s.contrast) { s.copy(contrast = it) }
        }
        ui.section("Warna") {
        slider("Saturation", 0f, 2f, s.saturation) { s.copy(saturation = it) }
        ui.chips(listOf("none" to "Netral", "warm" to "Warm", "cool" to "Cool")
            .map { (id, label) -> Chip(label, s.grade == id) { host.edit(s.copy(grade = id)) } })
        }
        ui.section("LUT") {
        ui.text(if (s.lut.isEmpty()) "LUT: tidak aktif" else "LUT aktif: ${Uri.parse(s.lut).lastPathSegment?.substringAfterLast('/')}")
        ui.chips(listOf(Chip("Impor LUT .cube") { host.pick(Pick.LUT) }) +
            if (s.lut.isEmpty()) emptyList() else listOf(Chip("Lepas LUT") { host.edit(s.copy(lut = "")) }))
        }
        ui.section("Preset warna") { presets(ui, host) }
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
                    tag = "vt:tile"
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

        ui.section("Effect library") { library(ui, host, saved) }
        ui.text("Stack efek", muted = false)
        val stack = EffectCatalog.stack(s)
        if (stack.isEmpty() && s.lut.isEmpty()) { if (s.fx.isEmpty()) ui.text("Belum ada efek aktif.") }
        else ui.section("Sedang dipakai") { ui.chips(stack.map { e -> Chip("${e.label} ✕", true) { host.edit(e.toggle(s)) } } +
            if (s.lut.isEmpty()) emptyList() else listOf(Chip("LUT ✕", true) { host.edit(s.copy(lut = "")) })) }

        FxPanel.build(ui, host, add = false)
    }

    /** Disimpan di sini agar tidak hilang saat panel dibangun ulang (pasang/favorit). */
    private var query = ""
    private var picked: String? = null

    private fun library(ui: EditorUi, host: EditorHost, saved: android.content.SharedPreferences) {
        val s = host.session.engine.state
        val favorites = saved.getStringSet("favoriteEffects", emptySet()).orEmpty().toSet()
        val items = EffectCatalog.library(EditorPresets.loadEffects(VailsFiles.packsDir(ui.context)))
        val history = saved.getString("recentEffects", "").orEmpty()
        fun change(e: Effect, apply: (EditState) -> Unit) {
            val next = e.toggle(s)
            if (next == s) host.say("stack penuh") else apply(next)
        }
        fun choose(e: Effect) = change(e) {
            if (!e.isOn(s)) saved.edit().putString("recentEffects", EffectCatalog.remember(history, e.id)).apply()
            host.edit(it)
        }
        val recent = EffectCatalog.recent(history, items)
        val selected = saved.getString("libraryCategory", "").orEmpty()
        val search = android.widget.EditText(ui.context).apply {
            hint = "Cari efek..."
            contentDescription = "Cari efek"
            setText(query)
            setSingleLine()
            textSize = 14f
            tag = "vt:chip vt:text"
            minHeight = ui.dp(48)
            setPadding(ui.dp(12), 0, ui.dp(12), 0)
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH or
                android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
        }
        ui.add(search)
        val filters = listOf("" to "Semua", EffectCatalog.FAVORITES to "Favorit", "recent" to "Terbaru") +
            EffectCategory.values().map { it.name to it.label }
        // Kategori tanpa efek disembunyikan (Compositing tetap: mengarahkan ke Layers).
        val used = items.filter { it.available }.map { it.category.name }.toSet() + EffectCategory.COMPOSITING.name
        fun icon(id: String) = ui.context.getDrawable(when (id) {
            "" -> com.vails.core.R.drawable.ic_sparkles
            EffectCatalog.FAVORITES -> com.vails.core.R.drawable.ic_bookmark
            "recent" -> com.vails.core.R.drawable.ic_reset
            EffectCategory.COLOR.name -> com.vails.core.R.drawable.ic_palette
            EffectCategory.COMPOSITING.name -> com.vails.core.R.drawable.ic_layers
            else -> com.vails.core.R.drawable.ic_art
        })?.mutate()
        ui.tiles(filters.filter { (id, _) -> EffectCategory.values().none { it.name == id } || id in used }.map { (id, label) ->
            Tile(label, id == selected, icon(id)) { saved.edit().putString("libraryCategory", id).apply(); host.rebuild() }
        }, minCellDp = 72, max = 4)
        // Hanya hasil yang digambar ulang saat mengetik, agar fokus dan keyboard tetap.
        val results = LinearLayout(ui.context).apply { orientation = LinearLayout.VERTICAL }
        val raw = host.session.thumbnailSource
        val source = raw?.let { b ->
            val k = 160f / maxOf(b.width, b.height)
            Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true)
        }
        // Gambar preview dari paket didahulukan; selain itu efek dirender di atas bingkai asli.
        val loader = LazyThumbs(results, thumbs)
        // Renderer sendiri agar thread thumbnail tidak mengunci renderer preview.
        val renderer = PhotoRenderer(ui.context.applicationContext)
        fun thumbnail(e: Effect, view: ImageView, show: (Bitmap) -> Unit) {
            val file = e.preview
            val look = e.toggle(EditState())
            val key = file?.let { "${it.path}/${it.lastModified()}" }
                ?: raw?.let { "${System.identityHashCode(it)}/${look.hashCode()}" } ?: return
            loader.add(view, key, { if (file != null) decodePreview(file) else source?.let { renderer.render(it, look, 0) } }, show)
        }
        val screen = ui.context.resources.configuration
        // Landscape: panel berada di samping kanvas, jadi lebarnya bukan lebar layar.
        val width = if (screen.screenWidthDp > screen.screenHeightDp) screen.screenWidthDp * 4 / 9 else screen.screenWidthDp
        val columns = if (width >= 360) 3 else 2
        fun label(value: String, style: String, size: Float) = TextView(ui.context).apply {
            text = value; tag = style; textSize = size; gravity = Gravity.CENTER
        }
        fun render() {
            results.removeAllViews()
            loader.clear()
            val pool = if (selected == "recent") recent else EffectCatalog.filtered(items, selected, favorites)
            val shown = EffectCatalog.search(pool, query)
            if (shown.isEmpty()) results.addView(label(when {
                query.isNotBlank() -> "Tidak ada efek yang cocok dengan \"${query.trim()}\"."
                selected == EffectCatalog.FAVORITES -> "Belum ada favorit. Pilih efek lalu ketuk ☆."
                selected == "recent" -> "Belum ada efek yang dipakai."
                selected == EffectCategory.COMPOSITING.name -> "Overlay, blend, dan mask ada di Studio · Layers."
                else -> "Belum tersedia di kategori ini."
            }, "vt:text.muted", 13f))
            shown.chunked(columns).forEach { part ->
                val row = LinearLayout(ui.context)
                part.forEach { e ->
                    val on = e.isOn(s)
                    val cell = LinearLayout(ui.context).apply {
                        orientation = LinearLayout.VERTICAL
                        tag = "vt:tile"
                        isSelected = e.id == picked
                        contentDescription = "${e.label}, ${e.category.label}" + if (on) ", terpasang" else ""
                        setPadding(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3))
                        setOnClickListener {
                            picked = e.id
                            // Ketuk = pratinjau saja; pemasangan lewat tombol di bawah.
                            if (on) host.preview(s) else change(e) { next -> host.preview(next) }
                            render()
                        }
                    }
                    // Tanpa media belum ada gambar: ikon pengganti menjaga ukuran kartu.
                    val image = ImageView(ui.context).apply {
                        background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = ui.dp(12).toFloat() }
                        clipToOutline = true
                        scaleType = ImageView.ScaleType.CENTER
                        setImageResource(com.vails.core.R.drawable.ic_sparkles)
                        setColorFilter(com.vails.core.theme.ThemeManager.current.colors.primary)
                    }
                    cell.addView(image, LinearLayout.LayoutParams(-1, ui.dp(84)))
                    thumbnail(e, image) { bitmap ->
                        image.clearColorFilter()
                        image.scaleType = ImageView.ScaleType.CENTER_CROP
                        image.setImageBitmap(bitmap)
                    }
                    val marks = e.label + if (e.id in favorites) " ★" else ""
                    cell.addView(label(marks, "vt:text", 12f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                    cell.addView(label(if (on) "● Terpasang" else e.category.label,
                        if (on) "vt:text.primary" else "vt:text.muted", 10f).apply { maxLines = 1 })
                    row.addView(cell, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(ui.dp(2), ui.dp(2), ui.dp(2), ui.dp(2)) })
                }
                repeat(columns - part.size) { row.addView(android.view.View(ui.context), LinearLayout.LayoutParams(0, 1, 1f)) }
                results.addView(row, LinearLayout.LayoutParams(-1, -2))
            }
            shown.firstOrNull { it.id == picked }?.let { e ->
                val on = e.isOn(s)
                val favorite = e.id in favorites
                results.addView(label("${e.label} · ${e.category.label} · ${e.source}", "vt:text.muted", 12f))
                val bar = LinearLayout(ui.context)
                bar.addView(label(if (on) "Lepas efek" else "Terapkan efek", "vt:btn.primary", 14f).apply {
                    setOnClickListener { choose(e) }
                }, LinearLayout.LayoutParams(0, ui.dp(48), 1f))
                bar.addView(label(if (favorite) "★" else "☆", "vt:text", 22f).apply {
                    contentDescription = if (favorite) "Hapus ${e.label} dari favorit" else "Jadikan ${e.label} favorit"
                    setOnClickListener {
                        saved.edit().putStringSet("favoriteEffects", if (favorite) favorites - e.id else favorites + e.id).apply()
                        host.rebuild()
                    }
                }, LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)))
                results.addView(bar, LinearLayout.LayoutParams(-1, -2))
            }
            com.vails.core.theme.ThemeManager.current.apply(results)
        }
        render()
        ui.add(results)
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(t: android.text.Editable) {
                query = t.toString()
                render()
            }
        })
        ui.text("Belum tersedia: " + EffectCatalog.ALL.filterNot { it.available }.joinToString { it.label })
    }

    /** Gambar paket didekode mengecil agar berkas beresolusi besar tidak menghabiskan memori. */
    private fun decodePreview(file: java.io.File): Bitmap? {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 320) sample *= 2
        return android.graphics.BitmapFactory.decodeFile(file.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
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

    /** Layer teks & gambar: urutan, sembunyi, kunci, waktu tampil. */
    private fun stack(ui: EditorUi, host: EditorHost) {
        val s = host.session.engine.state
        val list = s.layers
        val layer = list.find { it.id == LayerStack.selected } ?: list.lastOrNull()
        fun apply(next: List<Layer>) { host.edit(s.copy(layers = next)); host.rebuild() }
        fun change(next: Layer) = apply(list.map { if (it.id == next.id) next else it })
        fun type(current: Layer?) = com.vails.core.ui.VailsInputSheet(ui.context as android.app.Activity, "Layer teks")
            .field("Isi teks", current?.value.orEmpty(), 3)
            .show { values ->
                val value = values[0].trim()
                if (value.isNotEmpty()) {
                    if (current != null) change(current.copy(value = value))
                    else Layer(System.currentTimeMillis(), true, value).let { LayerStack.selected = it.id; apply(list + it) }
                }
                null
            }
        ui.section("Layer teks & gambar") {
            ui.chips(
                Chip("+ Teks") { if (list.size < LayerStack.MAX) type(null) else host.say("maksimal ${LayerStack.MAX} layer") },
                Chip("+ Gambar") { host.pick(Pick.LAYER) },
            )
            // Paling atas tampil paling depan.
            ui.chips(list.reversed().map { l ->
                val name = if (l.isText) l.value.take(12) else "Gambar ${list.indexOf(l) + 1}"
                Chip((if (l.hidden) "(sembunyi) " else "") + (if (l.locked) "(kunci) " else "") + name, l.id == layer?.id) {
                    LayerStack.selected = l.id; host.rebuild()
                }
            })
        }
        if (layer == null) return
        val i = list.indexOf(layer)
        ui.section("Atur layer") {
            ui.chips(
                Chip("Naik") { if (i < list.lastIndex) apply(TimelineLayer.moved(list, i, i + 1)) },
                Chip("Turun") { if (i > 0) apply(TimelineLayer.moved(list, i, i - 1)) },
                Chip(if (layer.hidden) "Tampilkan" else "Sembunyikan") { change(layer.copy(hidden = !layer.hidden)) },
                Chip(if (layer.locked) "Buka kunci" else "Kunci") { change(layer.copy(locked = !layer.locked)) },
                Chip("Hapus layer") { apply(list - layer) },
            )
            if (layer.locked) return@section
            if (layer.isText) ui.chips(
                Chip("Ubah teks") { type(layer) },
                Chip("Warna") {
                    val colors = listOf(-1, -256, -65536, -16711681, -16777216)
                    change(layer.copy(color = colors[(colors.indexOf(layer.color) + 1) % colors.size]))
                },
            )
            val percent = { v: Float -> "${(v * 100).toInt()}%" }
            ui.compactSlider("Ukuran", .05f, 1f, layer.size, percent) { change(layer.copy(size = it)) }
            ui.compactSlider("Opasitas", 0f, 1f, layer.opacity, percent) { change(layer.copy(opacity = it)) }
            if (host.session.isTimed) {
                val total = (host.session.endMs - s.inMs).coerceAtLeast(100).toFloat()
                val clock = { v: Float -> com.vails.contract.TimeFormat.clock(v.toLong()) }
                ui.compactSlider("Mulai", 0f, total, layer.startMs.toFloat(), clock) { change(layer.copy(startMs = it.toLong())) }
                ui.compactSlider("Selesai", 0f, total, if (layer.endMs > 0) layer.endMs.toFloat() else total, clock) {
                    change(layer.copy(endMs = if (it >= total) 0 else it.toLong().coerceAtLeast(layer.startMs + 100)))
                }
            }
        }
    }

    private fun layers(ui: EditorUi, host: EditorHost) {
        stack(ui, host)
        val s = host.session.engine.state
        val has = s.overlay.isNotEmpty()
        // Opasitas sebelum disembunyikan disimpan agar bertahan setelah aplikasi ditutup.
        val saved = ui.context.getSharedPreferences("studio", android.content.Context.MODE_PRIVATE)
        ui.section("Layer") {
        ui.text("Dasar: media utama")
        ui.text(if (!has) "Overlay: belum ada (engine mendukung satu overlay)" else "Overlay: 1 foto" + if (s.opacity == 0f) " (tersembunyi)" else "")
        ui.chips(Chip(if (has) "Ganti overlay" else "Tambah overlay") { host.pick(Pick.OVERLAY) })
        }
        if (!has) return
        ui.section("Tampilan overlay") {
        ui.chips(
            Chip(if (s.opacity == 0f) "Tampilkan" else "Sembunyikan") {
                if (s.opacity > 0f) saved.edit().putFloat("opacity", s.opacity).apply()
                host.edit(s.copy(opacity = if (s.opacity == 0f) saved.getFloat("opacity", 1f) else 0f))
            },
            Chip("Hapus overlay") { host.edit(s.copy(overlay = "")) },
        )
        }
        ui.section("Blend mode") {
        ui.chips(listOf("normal" to "Normal", "multiply" to "Multiply", "screen" to "Screen")
            .map { (id, label) -> Chip(label, s.blend == id) { host.edit(s.copy(blend = id)) } })
        }
        ui.section("Mask & opasitas") {
        ui.chips(listOf("none" to "Tanpa mask", "circle" to "Lingkaran", "left" to "Gradasi kiri", "top" to "Gradasi atas")
            .map { (id, label) -> Chip(label, s.mask == id) { host.edit(s.copy(mask = id)) } })
        ui.compactSlider("Opasitas", 0f, 1f, s.opacity, { "${(it * 100).toInt()}%" }, { host.preview(s.copy(opacity = it)) }) {
            host.edit(s.copy(opacity = it))
        }
        }
    }

    private fun audio(ui: EditorUi, host: EditorHost) {
        val session = host.session
        if (!session.isTimed) { ui.text("Buka video atau audio untuk analisis dan mastering."); return }
        val meter = session.meter
        ui.section("Audio analyzer") {
        ui.text(meter?.let { "Peak %.1f dB · RMS %.1f dB".format(it.peakDb, it.rmsDb) } ?: "Level belum dianalisis")
        meter?.let { ui.view(MeterView(ui.context, it), 110) }
        ui.chips(Chip("Analisis level") { session.analyze { host.rebuild() } })
        }
        val s = session.engine.state
        val has = s.track2.isNotEmpty()
        ui.section("Track audio 2") {
        ui.chips(listOf(Chip(if (has) "Ganti audio" else "Tambah audio") { host.pick(Pick.TRACK2) }) +
            if (has) listOf(Chip("Lepas audio") { host.edit(s.copy(track2 = "")) }) else emptyList())
        if (has) ui.compactSlider("Volume", 0f, 1f, s.track2Volume, { "${(it * 100).toInt()}%" }) { host.edit(s.copy(track2Volume = it)) }
        }
        ui.section("Master WAV") {
        ui.text("Puncak dinormalisasi ke -1 dBFS")
        ui.chips(
            Chip("Master WAV") { session.master(0) },
            Chip("Master + fade 2 dtk") { session.master(2000) },
        )
        }
        ui.text("Equalizer dan volume track utama belum tersedia.")
    }

    private fun export(ui: EditorUi, host: EditorHost) {
        val session = host.session
        val p = session.profile
        ui.section("Profil") {
        ui.chips((ExportProfiles.ALL + EditorPresets.loadExportProfiles(VailsFiles.packsDir(ui.context)))
            .map { q -> Chip(q.label, p == q) { session.profile = q; host.rebuild() } })
        }
        val video = session.hasVideo
        val audioOnly = session.isTimed && !video
        fun group(title: String, value: String) { ui.text(title, muted = false); ui.text(value) }
        ui.section("Output") {
        val side = if (video) p.videoHeight else p.maxSide
        if (!audioOnly) {
            group("Resolusi", if (side == 0) "Asli" else if (video) "Tinggi maks. $side px" else "Sisi maks. $side px")
        }
        if (video) {
            group("Frame rate", "Ditentukan renderer")
            group("Bitrate", p.videoBitrate)
        } else if (!audioOnly) group("Kualitas", p.quality.toString())
        group("Format", if (video) "MP4 (render) / sesuai jalur ekspor" else if (audioOnly) "Sesuai jalur ekspor audio" else p.ext.uppercase())
        }
        ui.section("Render") {
        if (video) ui.chips(Chip("Render video") { session.renderVideo() })
        else ui.text("Ketuk Ekspor di bar atas untuk menyimpan.")
        }
    }
}
