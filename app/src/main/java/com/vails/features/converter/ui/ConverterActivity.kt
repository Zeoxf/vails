package com.vails.features.converter.ui

import com.vails.core.ui.VailsModalHost
import com.vails.features.converter.probe.PlanAction
import com.vails.features.converter.probe.ExecutionTier
import com.vails.contract.EmbeddedStage
import com.vails.features.converter.exec.PhotoBake
import com.vails.features.converter.exec.BridgeEngine
import com.vails.features.converter.exec.FfmpegRuntime
import com.vails.contract.EngineAvailability
import com.vails.contract.EngineStatus
import com.vails.features.converter.exec.ResultImporter
import com.vails.contract.ConverterHostRegistry
import com.vails.core.ui.VailsConfirmSheet

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import com.vails.contract.ConversionInput
import com.vails.contract.ConversionMode
import com.vails.contract.ConversionPreset
import com.vails.features.converter.PresetPacks
import com.vails.contract.ConversionRequest
import com.vails.contract.ConversionResult
import com.vails.contract.ConverterParams
import com.vails.contract.DuplicateChoice
import com.vails.contract.MediaGroup
import com.vails.contract.ModuleRouter
import com.vails.contract.VailsFiles
import com.vails.core.theme.ThemeApplier
import com.vails.core.theme.ThemeManager
import com.vails.core.ui.Severity
import com.vails.core.ui.Ui
import com.vails.core.ui.VailsDialog
import com.vails.core.ui.VailsInputSheet
import com.vails.core.ui.VailsToast
import com.vails.features.converter.exec.ConversionRunner
import com.vails.features.converter.exec.JobEvent
import com.vails.features.converter.exec.JobState
import com.vails.features.converter.probe.CapabilityRouter
import com.vails.features.converter.probe.EngineState
import com.vails.features.converter.probe.MediaProbe
import com.vails.features.converter.probe.ProbeResult
import java.io.File
import java.util.concurrent.CountDownLatch
import com.vails.contract.Failures
import com.vails.core.recovery.Recovery
import java.util.concurrent.TimeUnit

/** Pembungkus layar penuh untuk handoff dari Viewer/Downloader. */
class ConverterActivity : Activity() {
    private var stage: ConverterStage? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Recovery.enter(this, "converter") {
            val content = LinearLayout(this)
            setContentView(content)
            val created = ConverterStage(this, content).also { stage = it }
            created.create(intent, savedInstanceState)
            ThemeManager.bind(this, content) { created.applyTheme() }
        }
    }

    override fun onStart() { super.onStart(); stage?.start() }
    override fun onStop() { stage?.stop(); super.onStop() }
    override fun onDestroy() { stage?.close(); super.onDestroy() }
    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); stage?.save(outState) }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        stage?.result(requestCode, resultCode, data)
    }
}

/** Layar Converter: header + badge kapabilitas, 3 mode preset, antrean (Kartu/Tabel), aksi akhir. */
class ConverterStage(private val activity: Activity, private val content: LinearLayout) : EmbeddedStage {
    private class Item(val id: Long, val uri: Uri, val name: String, val assetId: String?) {
        var probe: ProbeResult? = null
        var state: JobState = JobState.QUEUED
        var line = ""
        var thumb: android.graphics.Bitmap? = null
    }

    private val ui = Handler(Looper.getMainLooper())
    private val worker = com.vails.contract.GuardedExecutor("converter")
    private val items = ArrayList<Item>()
    private val logLines = ArrayList<String>()
    private var nextId = 1L
    private var mode = ConversionMode.QUICK
    private var preset = ConversionPreset.SOCIAL_MP4
    private var studio: ConversionPreset? = null
    private var clipIn: Long? = null
    private var clipOut: Long? = null
    private val selected = HashSet<Long>()
    private var allowBridge = false // izin berlaku selama layar ini terbuka
    private var table = false
    private var quality = 1
    private var normalize = false
    private var outName = ""
    private var showOptions = false
    private val openSections = HashSet<String>()
    private var retryOnly: Long? = null
    private lateinit var preview: android.widget.ImageView
    private var runner: ConversionRunner? = null
    private var results: List<ConversionResult> = emptyList()

    private lateinit var presetRow: LinearLayout
    private lateinit var engineText: TextView
    private lateinit var modeRow: LinearLayout
    private var toolsShown = false
    private lateinit var list: ListView
    private lateinit var status: TextView
    private lateinit var post: LinearLayout
    private lateinit var controls: LinearLayout
    private val adapter = ItemAdapter()
    private lateinit var info: TextView
    private lateinit var remove: TextView
    private lateinit var targets: LinearLayout
    private lateinit var progress: android.widget.ProgressBar

    // Cache Drawable per tema: tidak dibuat ulang saat bind/fling.
    private var cacheOwner: ThemeApplier? = null
    private val drawables = HashMap<String, Drawable>()
    private fun cached(key: String, make: (ThemeApplier) -> Drawable): Drawable {
        val t = ThemeManager.current
        if (cacheOwner !== t) { drawables.clear(); cacheOwner = t }
        return drawables.getOrPut(key) { make(t) }.constantState?.newDrawable()?.mutate() ?: make(t)
    }

    private val engines get() = EngineState(
        ffmpegInstalled = FfmpegRuntime.usable(activity),
        bridgeAllowed = allowBridge,
    )

    override fun create(intent: Intent?, state: Bundle?) {
        content.orientation = LinearLayout.VERTICAL
        val p = Ui.dp(activity, 14); content.setPadding(p, p, p, p)
        if (intent != null) intake(intent)
        state?.getStringArrayList("converterUris")?.forEach { addItem(Uri.parse(it), null) }
        build()
    }

    override fun applyTheme() = build()

    override fun save(out: Bundle) {
        out.putStringArrayList("converterUris", ArrayList(items.map { it.uri.toString() }))
    }

    private val engineChanged: () -> Unit = { refresh() }
    private var probing = false

    /** Uji muat di latar; chip diperbarui begitu hasilnya ada. */
    private fun probeEngine() {
        if (probing) return
        probing = true
        val app = activity.applicationContext
        Thread {
            try { EngineAvailability.probe(app) }
            catch (e: Exception) { Failures.report("converter", "uji mesin", e) }
            ui.post { probing = false; if (!activity.isDestroyed) refresh() }
        }.start()
    }

    private fun engineSheet() {
        val r = EngineAvailability.check(activity)
        val message = when (r.status) {
            EngineStatus.READY -> "Pustaka termuat. Konversi FFmpeg dijalankan di perangkat."
            EngineStatus.INSTALLED -> "Sedang diuji muat…"
            EngineStatus.NOT_INSTALLED -> "Pasang lewat menu Impor Paket."
            EngineStatus.NEEDS_UPDATE, EngineStatus.BROKEN -> "${r.detail ?: r.status.label}. Pasang ulang lewat Impor Paket."
            EngineStatus.INSTALLED_BLOCKED_BY_OS -> "${r.detail}\n\nAlternatif: aktifkan Termux Bridge (docs/BRIDGE.md), atau bangun APK dengan AAR FFmpegKit sebagai dependensi."
        }
        val dialog = VailsDialog.Builder(activity).setTitle("FFmpeg · ${r.status.label}").setMessage(message)
            .setNegativeButton("Tutup", null)
            .setNeutralButton("Salin Log Tersensor") { _, _ ->
                val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Diagnostik Vails", EngineAvailability.diagnostics(activity)))
                VailsToast.show(activity, "Log tersensor disalin", Severity.SUCCESS)
            }
        if (r.status == EngineStatus.INSTALLED_BLOCKED_BY_OS) {
            dialog.setPositiveButton("Pakai Termux") { _, _ -> if (!allowBridge) toggleBridge() }
        }
        dialog.show()
    }

    override fun start() { ModuleRouter.removeEngineListener(engineChanged); ModuleRouter.addEngineListener(engineChanged); refresh() }
    override fun stop() { ModuleRouter.removeEngineListener(engineChanged) }

    private var closed = false
    override fun close() {
        if (closed) return
        closed = true
        stop(); runner?.control?.cancel(); worker.shutdown()
    }

    // ---- Intake ----------------------------------------------------------------------------

    private fun intake(i: Intent) {
        val params = i.getBundleExtra("params")
        val ids = params?.getString(ConverterParams.ASSET_IDS)?.split(',').orEmpty()
        clipIn = params?.getString(ConverterParams.CLIP_IN_MS)?.toLongOrNull()
        clipOut = params?.getString(ConverterParams.CLIP_OUT_MS)?.toLongOrNull()
        params?.getString(ConverterParams.PRESET_ID)?.let { id -> (ConversionPreset.QUICK + PresetPacks.load(VailsFiles.packsDir(activity))).firstOrNull { it.id == id }?.let { preset = it } }
        val uris = ArrayList<Uri>()
        i.data?.let { uris += it }
        i.clipData?.let { c -> for (n in 0 until c.itemCount) c.getItemAt(n).uri?.let { uris += it } }
        uris.forEachIndexed { n, uri -> addItem(uri, ids.getOrNull(n)?.takeIf { it.isNotBlank() }) }
        if (items.size > 1) mode = ConversionMode.BATCH
    }

    private fun addItem(uri: Uri, assetId: String?) {
        if (items.any { it.uri == uri }) return
        results = emptyList()
        outName = ""
        val title = assetId?.let { com.vails.contract.ModuleRouter.defaultAssetResolver?.resolve(it)?.title }
        val name = title ?: queryName(uri)
        val item = Item(nextId++, uri, name, assetId)
        items += item
        worker.execute {
            val p = MediaProbe.probe(activity, uri, name, withHash = false)
            val small = runCatching { thumbnail(uri, p.group) }.getOrNull()
            ui.post { item.probe = p; item.thumb = small; item.line = ""; refresh() }
        }
    }

    /** Gambar kecil untuk foto dan video; dipanggil di thread kerja. */
    private fun thumbnail(uri: Uri, group: MediaGroup): android.graphics.Bitmap? {
        val full = when (group) {
            MediaGroup.PHOTO -> {
                val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                activity.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, o) }
                o.inSampleSize = maxOf(1, maxOf(o.outWidth, o.outHeight) / 192)
                o.inJustDecodeBounds = false
                activity.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, o) }
            }
            MediaGroup.VIDEO -> {
                val r = android.media.MediaMetadataRetriever()
                try { r.setDataSource(activity, uri); r.getFrameAtTime(0) } finally { r.release() }
            }
            else -> null
        } ?: return null
        return android.media.ThumbnailUtils.extractThumbnail(full, 144, 144)
    }

    private fun queryName(uri: Uri): String = try {
        activity.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    } catch (e: Exception) { null } ?: uri.lastPathSegment ?: "berkas"

    override fun result(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == PICK_RESULT && resultCode == Activity.RESULT_OK) {
            data?.data?.let { u -> background("Mengimpor…") { ResultImporter.import(activity, u, queryName(u)) } }
            return
        }
        if (requestCode == PICK_TREE) {
            val tree = data?.data
            val zip = items.firstOrNull()?.uri
            if (resultCode == Activity.RESULT_OK && tree != null && zip != null) background("Mengekstrak…") { extract(zip, tree) }
            return
        }
        if (requestCode != PICK || resultCode != Activity.RESULT_OK || data == null) return
        val picked = ArrayList<Uri>()
        data.data?.let { picked += it }
        data.clipData?.let { c -> for (n in 0 until c.itemCount) c.getItemAt(n).uri?.let { picked += it } }
        if (mode != ConversionMode.BATCH && runner == null && picked.isNotEmpty()) { items.clear(); selected.clear() }
        picked.forEach { u ->
            try { activity.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (e: Exception) { }
            addItem(u, null)
        }
        refresh()
    }

    // ---- Tampilan ---------------------------------------------------------------------------

    private fun build() {
        val t = ThemeManager.current
        val c = t.colors
        content.removeAllViews()
        fun text(s: String, size: Float, color: Int) = TextView(activity).apply { text = s; textSize = size; setTextColor(color) }

        status = text("", 13f, c.onBackground)
        val upper = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        // Di beranda nama modul sudah ada di header utama, jadi judul tidak diulang.
        val header = com.vails.core.ui.ModuleHeader(activity, com.vails.core.R.drawable.ic_converter,
            if (activity is ConverterActivity) "Converter" else null, "Ubah format video, audio, dan foto.")
        engineText = header.status
        upper.addView(header)
        val bar = LinearLayout(activity)
        bar.addView(chip("Diagnostik", false) { engineSheet() })
        bar.addView(chip("Perbaiki", false) { Ui.report(activity, ModuleRouter(activity).openPackageManager()) })
        upper.addView(bar)

        // 1. Pilih Media
        val card = panel().apply { background = cached("media") { it.card(16f) } }
        card.addView(text("Pilih Media", 17f, c.onBackground))
        val sources = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        sources.addView(chip("Album Vails", false) { librarySheet() }, cell())
        sources.addView(chip("File Perangkat", false) { pick() }, cell())
        card.addView(sources)
        info = text("", 13f, c.muted)
        val picked = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        preview = android.widget.ImageView(activity)
        picked.addView(preview, LinearLayout.LayoutParams(Ui.dp(activity, 56), Ui.dp(activity, 56)).apply { marginEnd = Ui.dp(activity, 10) })
        picked.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
        remove = chip("Hapus", false) { clearMedia() }
        picked.addView(remove)
        card.addView(picked)
        card.addView(status)
        upper.addView(card)

        // 3-5. Mode, preset, alat
        upper.addView(text("Mode", 15f, c.onBackground))
        modeRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        upper.addView(modeRow)
        upper.addView(text("Preset hasil", 15f, c.onBackground))
        targets = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        upper.addView(targets)
        presetRow = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        upper.addView(presetRow)

        // Satu halaman gulir: kontrol menjadi header daftar antrean.
        list = ListView(activity).apply { divider = null; isVerticalScrollBarEnabled = false }
        list.addHeaderView(upper, null, false)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, pos, _ ->
            val item = adapter.getItem(pos - list.headerViewsCount)
            if (runner == null && item != null) {
                if (mode != ConversionMode.BATCH) itemSheet(item)
                else {
                    if (!selected.remove(item.id)) selected.add(item.id)
                    adapter.notifyDataSetChanged()
                }
            }
        }
        list.setOnItemLongClickListener { _, _, pos, _ ->
            val item = adapter.getItem(pos - list.headerViewsCount)
            if (item != null && runner == null) itemSheet(item)
            item != null
        }
        content.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))

        // 6. Aksi
        progress = android.widget.ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply { isIndeterminate = true; visibility = View.GONE }
        content.addView(progress, LinearLayout.LayoutParams(-1, Ui.dp(activity, 6)))
        post = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        content.addView(post)
        controls = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        content.addView(controls)
        refresh()
    }

    private fun panel() = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        val pad = Ui.dp(activity, 12)
        setPadding(pad, pad, pad, pad)
    }

    private fun cell(height: Int = 48) = LinearLayout.LayoutParams(0, Ui.dp(activity, height), 1f).apply {
        setMargins(0, Ui.dp(activity, 4), Ui.dp(activity, 6), Ui.dp(activity, 4))
    }

    /** Baris berkolom tetap: tidak ada tombol yang terpotong ke samping. */
    private fun grid(into: LinearLayout, views: List<View>, columns: Int, height: Int = 48) {
        views.chunked(columns).forEach { part ->
            val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            part.forEach { row.addView(it, cell(height)) }
            repeat(columns - part.size) { row.addView(View(activity), cell(height)) }
            into.addView(row)
        }
    }

    private fun clearMedia() {
        if (runner != null) return
        items.clear(); selected.clear(); results = emptyList()
        clipIn = null; clipOut = null; outName = ""
        post.visibility = View.GONE
        refresh()
    }

    /** Kartu pilihan: ikon di atas label, status terpilih mengikuti tema. */
    private fun tile(label: String, icon: Int, on: Boolean, click: () -> Unit) = chip(label, on, click).apply {
        textSize = 12f
        maxLines = 3
        setPadding(Ui.dp(activity, 4), Ui.dp(activity, 8), Ui.dp(activity, 4), Ui.dp(activity, 6))
        isSelected = on
        setCompoundDrawablesWithIntrinsicBounds(0, icon, 0, 0)
        compoundDrawableTintList = textColors
    }

    private fun iconFor(ext: String) = when (ext) {
        "zip" -> com.vails.core.R.drawable.ic_package
        "mp3", "m4a", "aac", "wav", "ogg", "opus", "flac" -> com.vails.core.R.drawable.ic_audio
        "jpg", "png", "webp", "gif" -> com.vails.core.R.drawable.ic_picture
        else -> com.vails.core.R.drawable.ic_play
    }

    /** Target otomatis sesuai jenis berkas aktif. */
    private fun targetsFor(probe: ProbeResult?): List<ConversionPreset> {
        if (probe == null) return ConversionPreset.QUICK
        val g = probe.group
        fun t(id: String, label: String, ext: String, vararg params: Pair<String, String>) =
            ConversionPreset(id, label, ConversionMode.QUICK, g, ext, mapOf(*params))
        val media = when (g) {
            MediaGroup.VIDEO -> listOf(
                ConversionPreset.SOCIAL_MP4,
                t("light_mp4", "Kompres Ringan", "mp4", "maxHeight" to "720", "crf" to "30"),
                ConversionPreset.AUDIO_ONLY.copy(label = "Ekstrak Audio (M4A)"),
                t("video_mp3", "Ekstrak MP3", "mp3", "bitrateKbps" to "192"),
                t("video_webm", "Ubah ke WEBM", "webm"),
                t("video_gif", "Buat GIF", "gif"),
                t("video_frame", "Ambil Frame", "jpg"),
                t("trim_video", "Potong Klip", "mp4"),
            )
            MediaGroup.AUDIO -> {
                val same = probe.ext.lowercase().takeIf { it in listOf("mp3", "m4a", "aac", "wav", "ogg", "opus", "flac") } ?: "m4a"
                listOf(
                    t("audio_mp3", "MP3", "mp3"), t("audio_m4a", "AAC / M4A", "m4a"),
                    t("audio_ogg", "OGG", "ogg"), t("audio_opus", "OPUS", "opus"),
                    t("audio_wav", "WAV", "wav"), t("trim_audio", "Potong Audio", same),
                )
            }
            MediaGroup.PHOTO -> listOf(
                ConversionPreset.LIGHT_WEBP,
                t("photo_jpg", "JPG Kompres", "jpg", "quality" to "75"),
                t("photo_png", "PNG Lossless", "png"),
                t("photo_resize", "Resize & Strip EXIF", if (probe.ext.equals("png", true)) "png" else "jpg"),
            )
            else -> emptyList()
        }
        val manifest = t("bundle_md_json", "Bundle MD+JSON", "zip", "bundle" to "mdjson")
        val fromPacks = PresetPacks.load(VailsFiles.packsDir(activity)).filter { it.group == g }
        return media + fromPacks + ConversionPreset.BUNDLE_ZIP + manifest
    }

    private fun needsFfmpeg(probe: ProbeResult, p: ConversionPreset) =
        CapabilityRouter.plan(probe, p.targetExt, engines).action == PlanAction.INSTALL_MODULE

    private fun promptFfmpeg() {
        VailsModalHost.confirm(activity, "Perlu FFmpeg", "Format ini butuh mesin FFmpeg. Pasang lewat Impor Paket.", "Buka Impor Paket") {
            Ui.report(activity, ModuleRouter(activity).openPackageManager())
        }
    }

    private fun choose(p: ConversionPreset) {
        preset = p
        refresh()
        val probe = items.firstOrNull()?.probe ?: return
        if (needsFfmpeg(probe, p)) promptFfmpeg()
        else if (p.id.startsWith("trim_")) trimSheet()
        else if (p.id == "photo_resize") resizeSheet()
    }

    private fun refreshTargets() {
        targets.removeAllViews()
        if (mode == ConversionMode.STUDIO) return
        val first = items.firstOrNull()?.probe
        val choices = targetsFor(first)
        if (first != null && choices.none { it.id == preset.id }) preset = choices.first()
        grid(targets, choices.map { p ->
            val engine = first?.let {
                when (CapabilityRouter.plan(it, p.targetExt, engines).tier) {
                    ExecutionTier.NATIVE -> "Native"
                    ExecutionTier.BRIDGE -> "Bridge"
                    else -> "FFmpeg"
                }
            }
            tile(p.label + (engine?.let { "\n$it" } ?: ""), iconFor(p.targetExt), p.id == preset.id) { choose(p) }
        }, 3, 92)
    }

    private fun refreshInfo() {
        val item = items.firstOrNull()
        if (item == null) { info.text = "Belum ada media. Pilih dari Album atau perangkat."; return }
        val p = item.probe
        if (p == null) { info.text = "Memeriksa media…"; return }
        val badge = when (p.group) {
            MediaGroup.VIDEO -> "VIDEO"
            MediaGroup.AUDIO -> "AUDIO"
            MediaGroup.PHOTO -> "IMAGE"
            else -> "ARCHIVE/DOC"
        }
        val facts = listOfNotNull(
            "%.1f MB".format(p.sizeBytes / 1_048_576.0),
            if (p.durationMs > 0) com.vails.contract.TimeFormat.clock(p.durationMs) else null,
            if (p.width > 0 && p.height > 0) "${p.width}×${p.height}" else null,
        ).joinToString(" · ")
        val name = com.vails.core.ui.Redaction.name(activity, item.name)
        val more = if (items.size > 1) " (+${items.size - 1} berkas)" else ""
        info.text = "[$badge] $name$more\n$facts" + if (item.line.isNotEmpty()) "\n${item.line}" else ""
    }

    /** Seimbang = bawaan preset; Ringan mengecilkan; Tinggi menaikkan bitrate. */
    private fun withQuality(p: ConversionPreset): ConversionPreset {
        if (quality == 1 || p.targetExt == "zip") return p
        val light = quality == 0
        val m = HashMap(p.params)
        if (light) m["maxHeight"] = "720" else m.remove("maxHeight")
        m["crf"] = if (light) "30" else "20"
        m["quality"] = if (light) "60" else "95"
        m["bitrateKbps"] = if (light) "96" else "192"
        return p.copy(params = m)
    }

    private val LOUD_EXT = listOf("mp3", "ogg", "opus")

    private fun withNormalize(p: ConversionPreset) =
        if (normalize && p.targetExt in LOUD_EXT) p.copy(params = p.params + ("loudnorm" to "true")) else p

    private var resize: Map<String, String>? = null

    private fun resizeSheet() {
        VailsInputSheet(activity, "Compress/Resize")
            .field("Sisi terpanjang px (kosong = asli)", resize?.get("maxEdge") ?: "1920")
            .field("Kualitas 1-100 (PNG diabaikan)", resize?.get("quality") ?: "80")
            .show { v ->
                val edge = v[0].trim()
                val q = v[1].trim().toIntOrNull()
                if (edge.isNotEmpty() && (edge.toIntOrNull() ?: 0) !in 16..16000) "Sisi harus 16-16000"
                else if (q == null || q !in 1..100) "Kualitas harus 1-100"
                else {
                    resize = buildMap { if (edge.isNotEmpty()) put("maxEdge", edge); put("quality", q.toString()) }
                    refresh(); null
                }
            }
    }

    private fun withResize(p: ConversionPreset) =
        if (p.id == "photo_resize")
            p.copy(params = p.params + resize.orEmpty()) else p

    private fun trimSheet() {
        VailsInputSheet(activity, "Trim A-B")
            .field("Awal detik (kosong = dari awal)", clipIn?.let { (it / 1000.0).toString() } ?: "")
            .field("Akhir detik (kosong = sampai habis)", clipOut?.let { (it / 1000.0).toString() } ?: "")
            .show { v ->
                val a = v[0].trim().toDoubleOrNull()?.takeIf { it >= 0 }?.let { (it * 1000).toLong() }
                val b = v[1].trim().toDoubleOrNull()?.takeIf { it > 0 }?.let { (it * 1000).toLong() }
                if (a != null && b != null && b <= a) "Akhir harus lebih besar dari awal"
                else { clipIn = a; clipOut = b; refresh(); null }
            }
    }

    private fun nameSheet() {
        VailsInputSheet(activity, "Nama hasil").field("Tanpa ekstensi (kosong = otomatis)", outName).show { v ->
            outName = v[0].trim().substringBeforeLast('.'); refresh(); null
        }
    }

    private fun openTree() = activity.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), PICK_TREE)

    /** Nama diratakan (tanpa folder) sehingga entri ZIP tidak bisa keluar dari folder tujuan. */
    private fun extract(zip: Uri, tree: Uri): String = try {
        val dir = android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, android.provider.DocumentsContract.getTreeDocumentId(tree))
        var count = 0
        var total = 0L
        java.util.zip.ZipInputStream(activity.contentResolver.openInputStream(zip)!!.buffered()).use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val entry = input.nextEntry ?: break
                if (entry.isDirectory) continue
                require(count < 500) { "lebih dari 500 berkas" }
                val name = entry.name.replace('\\', '/').replace('/', '_').trimStart('.').ifEmpty { "berkas" }
                val doc = android.provider.DocumentsContract.createDocument(activity.contentResolver, dir, "application/octet-stream", name)!!
                activity.contentResolver.openOutputStream(doc)!!.use { out ->
                    while (true) {
                        val n = input.read(buf); if (n < 0) break
                        total += n; require(total <= 512L * 1024 * 1024) { "melebihi 512 MB" }
                        out.write(buf, 0, n)
                    }
                }
                count++
            }
        }
        "$count berkas diekstrak"
    } catch (e: Exception) { "Ditolak: ekstrak gagal (${e.message})" }

    private fun chip(label: String, on: Boolean, click: () -> Unit) = TextView(activity).apply {
        val t = ThemeManager.current
        text = label
        textSize = 14f
        gravity = Gravity.CENTER
        setPadding(Ui.dp(activity, 14), Ui.dp(activity, 8), Ui.dp(activity, 14), Ui.dp(activity, 8))
        background = if (on) android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(t.colors.primary, t.colors.accent))
            .apply { cornerRadius = Ui.dp(activity, 20).toFloat() } else cached("chip") { it.chip() }
        setTextColor(if (on) t.colors.onPrimary else t.colors.onBackground)
        setOnClickListener { click() }
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { setMargins(0, Ui.dp(activity, 6), Ui.dp(activity, 6), Ui.dp(activity, 6)) }
    }

    /** Segarkan isi; baris hanya diikat ulang bila tanda tangannya berubah (anti-blink). */
    private fun refresh() {
        if (!::presetRow.isInitialized || !::list.isInitialized) return
        val first = items.firstOrNull()?.probe
        modeRow.removeAllViews()
        ConversionMode.values().forEach { m ->
            val (hint, icon) = when (m) {
                ConversionMode.QUICK -> "Cepat" to com.vails.core.R.drawable.ic_send
                ConversionMode.STUDIO -> "Kontrol" to com.vails.core.R.drawable.ic_settings
                ConversionMode.BATCH -> "Massal" to com.vails.core.R.drawable.ic_layers
            }
            modeRow.addView(tile(m.name.lowercase().replaceFirstChar { it.uppercase() } + "\n" + hint, icon, m == mode) {
                mode = m; if (m != ConversionMode.STUDIO) studio = null; refresh()
            }, cell(80))
        }
        presetRow.removeAllViews()
        refreshTargets()
        refreshInfo()
        progress.visibility = if (runner != null) View.VISIBLE else View.GONE
        if (mode == ConversionMode.STUDIO) grid(targets, listOf(chip(studio?.let { "Studio · ${it.targetExt}" } ?: "Atur Studio…", studio != null) { studioSheet() }), 1)
        if (mode == ConversionMode.BATCH) grid(targets, listOf(chip(if (table) "Tampilan: Tabel" else "Tampilan: Kartu", false) { table = !table; refresh() }), 1)

        presetRow.addView(chip(if (showOptions) "Opsi & alat ▴" else "Opsi & alat ▾", false) { showOptions = !showOptions; refresh() }, LinearLayout.LayoutParams(-1, Ui.dp(activity, 48)))
        val engine = EngineAvailability.check(activity).status
        if (engine == EngineStatus.INSTALLED) probeEngine()
        if (showOptions) {
            val size = ArrayList<View>()
            val audio = ArrayList<View>()
            val output = ArrayList<View>()
            val more = ArrayList<View>()
            if (mode != ConversionMode.STUDIO) {
                size += chip("Kualitas: ${listOf("Ringan", "Seimbang", "Tinggi")[quality]}", false) { quality = (quality + 1) % 3; refresh() }
                if (preset.id == "photo_resize") size += chip("Ukuran & kualitas", resize != null) { resizeSheet() }
                output += chip(if (outName.isEmpty()) "Nama hasil" else "Nama: $outName", outName.isNotEmpty()) { nameSheet() }
                // Loudnorm hanya berlaku pada target yang selalu lewat FFmpeg/Bridge.
                if (preset.targetExt in LOUD_EXT) audio += chip(if (normalize) "Normalize ✓" else "Normalize", normalize) { normalize = !normalize; refresh() }
                if (first?.group?.name in listOf("VIDEO", "AUDIO")) output += chip(if (clipIn != null || clipOut != null) "Trim ✓" else "Trim A-B", clipIn != null || clipOut != null) { trimSheet() }
            }
            if (first?.group?.name == "PHOTO") more += chip("Bake Redaksi", false) { mode = ConversionMode.STUDIO; refresh(); studioSheet() }
            if (first?.group?.name == "ARCHIVE") more += chip("Ekstrak", false) { openTree() }
            more += chip("Handoff", false) { handoff() }
            more += chip(if (allowBridge) "Termux ✓" else "Termux", allowBridge) { toggleBridge() }
            more += chip("Impor hasil", false) { openFile(PICK_RESULT, "*/*") }
            val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            listOf("Resolusi & kualitas" to size, "Audio" to audio, "Nama & potong" to output, "Alat lain" to more)
                .filter { it.second.isNotEmpty() }.forEach { (title, tools) ->
                    val open = title in openSections
                    box.addView(chip(title + if (open) " ▴" else " ▾", false) {
                        if (!openSections.remove(title)) openSections.add(title)
                        refresh()
                    }, LinearLayout.LayoutParams(-1, Ui.dp(activity, 48)))
                    if (open) grid(box, tools, 2)
                }
            presetRow.addView(box)
            if (!toolsShown) { box.alpha = 0f; box.animate().alpha(1f).setDuration(180).start() }
        }
        toolsShown = showOptions
        val colors = ThemeManager.current.colors
        val (dot, label) = when (engine) {
            EngineStatus.READY -> colors.ok to "FFmpeg aktif"
            EngineStatus.INSTALLED -> colors.muted to "Menguji FFmpeg…"
            EngineStatus.NOT_INSTALLED -> colors.warn to "Perlu modul FFmpeg · Native & ZIP tetap bisa"
            else -> colors.bad to "Fallback Native-ZIP · ${engine.label}"
        }
        val free = com.vails.core.ui.ModuleHeader.storage(VailsFiles.convertedDir(activity).usableSpace)
        engineText.text = android.text.SpannableString("● $label · $free").apply { setSpan(android.text.style.ForegroundColorSpan(dot), 0, 1, 0) }

        val busy = runner != null
        preview.setImageBitmap(items.firstOrNull()?.thumb)
        preview.visibility = if (items.firstOrNull()?.thumb == null) View.GONE else View.VISIBLE
        remove.visibility = if (items.isEmpty() || busy) View.GONE else View.VISIBLE
        status.text = "${items.size} berkas dipilih" + if (busy) " · berjalan" else ""
        controls.removeAllViews()
        if (!busy) controls.addView(action("Konversi Sekarang", true) { convert() }.apply {
            background = cached("primary") { it.gradient(it.spec.gradients.primary, Ui.dp(activity, 24).toFloat()) }
            textSize = 17f
            layoutParams = LinearLayout.LayoutParams(-1, Ui.dp(activity, 56)).apply { topMargin = Ui.dp(activity, 6); bottomMargin = Ui.dp(activity, 6) }
            alpha = if (items.isEmpty()) 0.5f else 1f
        })
        else {
            val paused = runner?.control?.isPaused == true
            controls.addView(action(if (paused) "Lanjut" else "Jeda", false) { runner?.control?.let { if (it.isPaused) it.resume() else it.pause() }; refresh() })
            controls.addView(action("Batal", false) { runner?.control?.cancel() })
        }
        controls.addView(action("Salin Log", false) { copyLog() }.apply { layoutParams = LinearLayout.LayoutParams(-1, Ui.dp(activity, 48)) })
        adapter.notifyDataSetChanged()
    }

    private fun action(label: String, main: Boolean, click: () -> Unit) = chip(label, main, click)

    private fun itemSheet(item: Item) {
        VailsDialog.Builder(activity).setTitle(com.vails.core.ui.Redaction.name(activity, item.name))
            .setItems(arrayOf("Konversi berkas ini lagi", "Hapus dari antrean"), DialogInterface.OnClickListener { _, which ->
                if (runner != null) return@OnClickListener
                if (which == 0) { retryOnly = item.id; convert(); retryOnly = null }
                else { items.remove(item); selected.remove(item.id); refresh() }
            }).show()
    }

    private inner class ItemAdapter : BaseAdapter() {
        private val sigs = HashMap<Long, String>()
        override fun getCount() = if (items.size > 1) items.size + (if (table) 1 else 0) else 0
        override fun getItem(p: Int) = items.getOrNull(p - if (table) 1 else 0)
        override fun getItemId(p: Int) = if (table && p == 0) 0L else items[p - if (table) 1 else 0].id
        override fun getViewTypeCount() = 2
        override fun getItemViewType(p: Int) = if (table && p == 0) 1 else 0
        override fun hasStableIds() = true

        override fun getView(p: Int, convert: View?, parent: ViewGroup): View {
            val t = ThemeManager.current
            val c = t.colors
            val tv = (convert as? TextView) ?: TextView(activity).apply {
                textSize = 13f
                val pad = Ui.dp(activity, 12)
                setPadding(pad, pad, pad, pad)
            }
            val item = getItem(p)
            val index = p - if (table) 1 else 0
            val sig = if (item == null) "head|$table|${System.identityHashCode(t)}" else
                "${item.id}|${item.state}|${item.line}|${item.probe?.group}|$table|$index|${item.thumb != null}|${preset.targetExt}|${mode == ConversionMode.BATCH && item.id in selected}|${System.identityHashCode(t)}"
            if (tv.tag == sig) return tv
            tv.tag = sig
            val picture = item?.thumb?.takeIf { !table }?.let {
                android.graphics.drawable.BitmapDrawable(activity.resources, it).apply { setBounds(0, 0, Ui.dp(activity, 48), Ui.dp(activity, 48)) }
            }
            tv.setCompoundDrawables(picture, null, null, null)
            tv.compoundDrawablePadding = Ui.dp(activity, 10)
            if (item == null) {
                tv.text = "Berkas | Jenis | Status"
                tv.setTextColor(c.onBackground)
                tv.background = cached("th") { it.tableHeader() }
            } else {
                val kind = item.probe?.group?.name?.lowercase() ?: "…"
                val size = item.probe?.let { " · ${it.sizeBytes / 1024} KB" } ?: ""
                tv.text = if (table) "${item.name} | $kind | ${item.state.name.lowercase()}"
                else QueueText.row(item.name, if (mode == ConversionMode.STUDIO) studio?.targetExt ?: "?" else preset.targetExt,
                    item.state.name.lowercase() + size, item.line)
                if (mode == ConversionMode.BATCH && item.id in selected) tv.text = "✓ ${tv.text}"
                tv.setTextColor(c.onBackground)
                tv.background = if (table) cached("tr${index % 2}${index == items.size - 1}") { it.tableRow(index, index == items.size - 1) }
                else cached("card") { it.card(14f) }
            }
            return tv
        }
    }

    // ---- Aksi -------------------------------------------------------------------------------

    private fun pick() {
        activity.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, mode == ConversionMode.BATCH), PICK)
    }

    private fun toggleBridge() {
        if (allowBridge) { allowBridge = false; refresh(); return }
        BridgeEngine.bridge(activity).unavailableReason()?.let { VailsToast.show(activity, it, Severity.DANGER); return }
        VailsConfirmSheet(activity, "Izinkan worker Termux?",
            "Dipakai untuk berkas sangat besar atau bila FFmpeg tidak ada. Salinan asli (termasuk metadata) ditaruh di folder Bridge sampai selesai. Folder harus di penyimpanan bersama (atur di Settings) dan worker harus berjalan.",
            "Izinkan") { allowBridge = true; refresh() }.show()
    }

    /** Ikat ulang hanya baris yang berubah dan sedang terlihat. */
    private fun updateRow(item: Item) {
        val pos = items.indexOf(item) + if (table) 1 else 0
        val child = list.getChildAt(pos + list.headerViewsCount - list.firstVisiblePosition) ?: return
        adapter.getView(pos, child, list)
    }

    private fun openFile(code: Int, type: String) {
        activity.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type), code)
    }

    private fun librarySheet() {
        val assets = ConverterHostRegistry.host?.recentAssets(20).orEmpty()
        if (assets.isEmpty()) { VailsToast.show(activity, "Library masih kosong", Severity.INFO); return }
        val labels = listOf("Semua (${assets.size} terbaru)") + assets.map { it.title }
        VailsDialog.Builder(activity).setTitle("Dari Library")
            .setItems(labels.toTypedArray(), DialogInterface.OnClickListener { _, which ->
                val chosen = if (which == 0) assets else listOf(assets[which - 1])
                if (mode != ConversionMode.BATCH && runner == null) { items.clear(); selected.clear() }
                chosen.forEach { addItem(Uri.parse(it.uri), it.id) }
                refresh()
            }).show()
    }

    /** Kirim berkas asli ke aplikasi pilihan pengguna; hanya setelah konfirmasi. */
    private fun handoff() {
        val chosen = if (mode == ConversionMode.BATCH && selected.isNotEmpty()) items.filter { it.id in selected } else items.toList()
        if (chosen.isEmpty()) { VailsToast.show(activity, "Pilih berkas dulu", Severity.WARNING); return }
        VailsConfirmSheet(activity, "Handoff ke aplikasi luar?",
            "${chosen.size} berkas asli dikirim apa adanya, termasuk metadata (lokasi/EXIF) dan tanpa redaksi.", "Kirim") {
            val uris = ArrayList(chosen.map { it.uri })
            val send = Intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*")
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            send.clipData = ClipData.newRawUri("vails", uris.first()).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
            try { activity.startActivity(Intent.createChooser(send, "Handoff")) }
            catch (e: Exception) { VailsToast.show(activity, "Tidak ada aplikasi penerima", Severity.DANGER) }
        }.show()
    }

    private fun background(label: String, work: () -> String) {
        VailsToast.show(activity, label, Severity.INFO)
        worker.execute {
            val msg = try {
                work()
            } catch (t: Throwable) {
                if (!Failures.recoverable(t)) throw t
                Failures.report("converter", label, t)
                "Ditolak/gagal: ${t.javaClass.simpleName}"
            }
            ui.post { VailsToast.show(activity, msg, if (msg.startsWith("Ditolak")) Severity.DANGER else Severity.SUCCESS); refresh() }
        }
    }

    private fun studioSheet() {
        val s = studio
        VailsInputSheet(activity, "Studio")
            .field("Format tujuan (mp4, webp, m4a…)", s?.targetExt ?: "webp")
            .field("Kualitas 1-100", s?.params?.get("quality") ?: "85")
            .field("Sisi maksimum px (kosong = asli)", s?.params?.get("maxEdge") ?: "")
            .field("Bitrate kbps (kosong = bawaan)", s?.params?.get("bitrateKbps") ?: "")
            .field("Trim awal detik (kosong = tidak)", clipIn?.let { (it / 1000).toString() } ?: "")
            .field("Trim akhir detik (kosong = tidak)", clipOut?.let { (it / 1000).toString() } ?: "")
            .field("Redaksi foto % x,y,w,h;… (kosong = tidak)", s?.params?.get("redact") ?: "")
            .field("Putar derajat (0/90/180/270)", s?.params?.get("rotate") ?: "0")
            .field("Crop foto % x,y,w,h (kosong = tidak)", s?.params?.get("crop") ?: "")
            .field("Watermark foto (kosong = tidak)", s?.params?.get("watermark") ?: "")
            .field("FPS video (kosong = asli)", s?.params?.get("fps") ?: "")
            .show("Terapkan") { v ->
                val ext = v[0].lowercase().removePrefix(".")
                val q = v[1].toIntOrNull()
                val a = v[4].toLongOrNull(); val b = v[5].toLongOrNull()
                when {
                    ext.isEmpty() -> return@show "Format tujuan wajib diisi"
                    q == null || q !in 1..100 -> return@show "Kualitas harus 1-100"
                    a != null && b != null && a >= b -> return@show "Trim awal harus lebih kecil dari akhir"
                    PhotoBake.areas(v[6]) == null || PhotoBake.areas(v[8]) == null -> return@show "Area harus x,y,w,h dalam persen"
                    v[7] !in listOf("", "0", "90", "180", "270") -> return@show "Putaran harus 0/90/180/270"
                }
                val params = buildMap {
                    listOf("redact" to v[6], "rotate" to v[7], "crop" to v[8], "watermark" to v[9])
                        .forEach { (k, x) -> if (x.isNotBlank() && x != "0") put(k, x.trim()) }
                    put("quality", q.toString())
                    v[2].toIntOrNull()?.let { put("maxEdge", it.toString()) }
                    v[3].toIntOrNull()?.let { put("bitrateKbps", it.toString()) }
                }
                val group = items.firstOrNull()?.probe?.group ?: MediaGroup.PHOTO
                // Video memakai kunci sendiri: tinggi, bitrate video, dan FPS.
                val video = ext in listOf("mp4", "mkv", "mov", "webm")
                val finalParams = if (!video) params else buildMap {
                    putAll(params); remove("quality"); remove("maxEdge"); remove("bitrateKbps")
                    v[2].toIntOrNull()?.takeIf { it > 0 }?.let { put("maxHeight", it.toString()) }
                    v[3].toIntOrNull()?.takeIf { it > 0 }?.let { put("videoKbps", it.toString()) }
                    v[10].toIntOrNull()?.takeIf { it > 0 }?.let { put("fps", it.toString()) }
                }
                studio = ConversionPreset("studio", "Studio", ConversionMode.STUDIO, group, ext, finalParams)
                clipIn = a?.times(1000); clipOut = b?.times(1000)
                refresh(); null
            }
    }

    private fun convert() {
        if (runner != null) return // cegah konversi ganda
        if (items.isEmpty()) { VailsToast.show(activity, "Pilih berkas dulu", Severity.WARNING); return }
        val p = if (mode == ConversionMode.STUDIO) studio ?: run { studioSheet(); return } else withResize(withNormalize(withQuality(preset)))
        items.firstOrNull()?.probe?.let { if (needsFfmpeg(it, p)) { promptFfmpeg(); return } }
        if (p.id.startsWith("trim_") && clipIn == null && clipOut == null) { trimSheet(); return }
        val targets = when {
            retryOnly != null -> items.filter { it.id == retryOnly }
            mode == ConversionMode.BATCH && selected.isNotEmpty() -> items.filter { it.id in selected }
            else -> items.toList()
        }
        // Jangan pernah mengekspor tanpa redaksi/watermark yang diminta.
        val edits = listOf("redact", "crop", "rotate", "watermark").any { it in p.params }
        if (edits && (p.targetExt !in listOf("jpg", "jpeg", "png", "webp") || targets.any { it.probe?.group != MediaGroup.PHOTO })) {
            VailsToast.show(activity, "Edit foto hanya untuk masukan dan hasil foto", Severity.DANGER); return
        }
        val named = if (outName.isNotEmpty() && targets.size == 1) p.copy(params = p.params + ("outName" to outName)) else p
        val request = try {
            ConversionRequest(targets.map { ConversionInput(it.uri, it.name, it.assetId) }, named, clipIn, clipOut, bakeRedaction = "redact" in p.params)
        } catch (e: IllegalArgumentException) { VailsToast.show(activity, e.message ?: "Permintaan tidak valid", Severity.DANGER); return }
        targets.forEach { it.state = JobState.QUEUED; it.line = "" }
        logLines.clear(); post.visibility = View.GONE
        val r = ConversionRunner(activity).also { runner = it }
        r.onDuplicate = ::askDuplicate
        refresh()
        worker.execute {
            val out = try {
                r.run(request, engines) { e -> ui.post { onTrace(e, p, targets) } }
            } catch (t: Throwable) {
                if (!Failures.recoverable(t)) throw t
                Failures.report("converter", "konversi ${p.id}", t)
                listOf(ConversionResult.Failed("Konversi gagal: ${t.javaClass.simpleName}", false))
            }
            ui.post { results = out; runner = null; if (!activity.isDestroyed) finished(out) }
        }
    }

    private fun onTrace(e: JobEvent, p: ConversionPreset, batch: List<Item>) {
        val hit = if (p.targetExt == "zip") batch else listOfNotNull(batch.getOrNull(e.jobIndex))
        hit.forEach { it.state = e.state; it.line = e.line; updateRow(it) }
        refreshInfo()
        logLines += "[${e.state.name}] ${e.line}"
    }

    /** Dipanggil dari thread kerja; menunggu pilihan pengguna (batas 2 menit → pakai yang ada). */
    private fun askDuplicate(existingId: String): DuplicateChoice {
        val latch = CountDownLatch(1)
        var choice = DuplicateChoice.REUSE_EXISTING
        ui.post {
            val labels = DuplicateChoice.values()
            VailsDialog.Builder(activity).setTitle("Hasil sudah ada")
                .setMessage("Konversi identik sudah pernah disimpan.")
                .setItems(labels.map { it.label }.toTypedArray(), DialogInterface.OnClickListener { _, which -> choice = labels[which]; latch.countDown() })
                .show()
        }
        latch.await(120, TimeUnit.SECONDS)
        return choice
    }

    private fun finished(out: List<ConversionResult>) {
        val ok = out.count { it is ConversionResult.Success || it is ConversionResult.Duplicate }
        val bad = out.filterIsInstance<ConversionResult.Failed>().size + out.filterIsInstance<ConversionResult.NeedsModule>().size
        VailsToast.show(activity, "$ok selesai, $bad gagal", if (bad == 0) Severity.SUCCESS else Severity.WARNING)
        refresh()
        val good = out.filterIsInstance<ConversionResult.Success>()
        post.removeAllViews()
        if (good.isNotEmpty()) {
            val assetId = good.lastOrNull { it.assetId != null }?.assetId
            val router = ModuleRouter(activity)
            val made = ArrayList<View>()
            made += action("Buka di Viewer", false) { assetId?.let { Ui.report(activity, router.openAsset(it)) } ?: noAsset() }
            made += action("Simpan ke Album", false) {
                if (assetId != null) VailsToast.show(activity, "Hasil sudah tersimpan di Album", Severity.SUCCESS) else noAsset()
            }
            made += action("Catatan", false) { assetId?.let { Ui.report(activity, router.openNotesFor(it)) } ?: noAsset() }
            made += action("Export Bundle", false) { bundleOutputs(good) }
            made += action("Bagikan", false) { share(good) }
            grid(post, made, 3)
            post.visibility = View.VISIBLE
        }
    }

    private fun noAsset() = VailsToast.show(activity,
        if (results.any { it is ConversionResult.Success && it.indexPending }) "Tersimpan, pengindeksan tertunda. Buka Album untuk mencoba lagi."
        else "Hasil ini bukan aset media; gunakan Bagikan", Severity.INFO)

    private fun bundleOutputs(good: List<ConversionResult.Success>) {
        val uris = good.flatMap { it.outputUris }
        items.clear(); selected.clear()
        uris.forEach { addItem(it, null) }
        preset = ConversionPreset.BUNDLE_ZIP; mode = ConversionMode.QUICK
        ui.postDelayed({ convert() }, 300)
    }

    private fun share(good: List<ConversionResult.Success>) {
        val uris = ArrayList(good.flatMap { it.outputUris })
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*").putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        activity.startActivity(Intent.createChooser(send, "Bagikan hasil"))
    }

    /** Log sudah disensor (URL/handle) oleh runner sebelum sampai ke sini. */
    private fun copyLog() {
        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Log Converter", logLines.joinToString("\n")))
        VailsToast.show(activity, "Log tersensor disalin", Severity.SUCCESS)
    }

    companion object { private const val PICK = 71; private const val PICK_TREE = 74; private const val PICK_RESULT = 73 }
}
