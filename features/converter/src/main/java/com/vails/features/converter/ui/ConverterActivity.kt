package com.vails.features.converter.ui

import com.vails.core.ui.VailsModalHost
import com.vails.features.converter.probe.PlanAction
import com.vails.features.converter.probe.ExecutionTier
import com.vails.contract.EmbeddedStage
import com.vails.features.converter.exec.PhotoBake
import com.vails.features.converter.exec.BridgeEngine
import com.vails.features.converter.exec.FfmpegRuntime
import com.vails.contract.EngineAvailability
import com.vails.core.ui.applyState
import com.vails.core.ui.UiState
import com.vails.core.ui.ModuleHeader
import com.vails.core.ui.EngineSheet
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
import com.vails.features.converter.ConvertOptions
import com.vails.features.converter.ConvertSetting
import com.vails.features.converter.PresetCatalog
import com.vails.core.ui.Tokens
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
    override fun attachBaseContext(base: android.content.Context) =
        super.attachBaseContext(com.vails.core.ui.AppTools.scaled(base))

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
        /** Format tujuan pekerjaan terakhir; null = belum pernah dikonversi. */
        var target: String? = null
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
    private var options = ConvertOptions()
    private var showOptions = false
    private var retryOnly: Long? = null
    private lateinit var preview: android.widget.ImageView
    private var runner: ConversionRunner? = null
    private var results: List<ConversionResult> = emptyList()

    private lateinit var presetRow: LinearLayout
    private lateinit var header: ModuleHeader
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

    private fun engineSheet() = EngineSheet.show(activity, "Pakai Termux" to { if (!allowBridge) toggleBridge() })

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
        options = options.copy(outName = "")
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
        header = ModuleHeader(activity, com.vails.core.R.drawable.ic_converter,
            if (activity is ConverterActivity) "Converter" else null, "Ubah format video, audio, dan foto.",
            { VailsFiles.convertedDir(activity) }, ::engineSheet)
        upper.addView(header)

        // Tiga kartu berjudul: media, mode, hasil.
        fun section(title: String) = panel().also { box ->
            box.background = cached(title) { it.card(16f) }
            box.addView(text(title, 15f, c.onBackground).apply { setPadding(0, 0, 0, Ui.dp(activity, 8)) })
            upper.addView(box, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Ui.dp(activity, 8) })
        }
        val card = section("Pilih Media")
        val sources = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        sources.addView(tile("Album Vails", com.vails.core.R.drawable.ic_viewer, false) { librarySheet() }, cell(80))
        sources.addView(tile("File Perangkat", com.vails.core.R.drawable.ic_folder_open, false) { pick() }, cell(80))
        card.addView(sources)
        info = text("", 13f, c.muted)
        val picked = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        preview = android.widget.ImageView(activity)
        picked.addView(preview, LinearLayout.LayoutParams(Ui.dp(activity, 56), Ui.dp(activity, 56)).apply { marginEnd = Ui.dp(activity, 10) })
        picked.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
        remove = chip("✕", false) { clearMedia() }.apply { contentDescription = "Hapus pilihan" }
        picked.addView(remove)
        card.addView(picked)
        card.addView(status)

        // 3-5. Mode, preset, alat
        modeRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        section("Mode konversi").addView(modeRow)
        val output = section("Preset hasil")
        targets = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        output.addView(targets)
        presetRow = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        output.addView(presetRow)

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
        clipIn = null; clipOut = null; options = options.copy(outName = "")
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
        // Kartu 16dp yang sama dengan kartu alat editor.
        background = ThemeManager.current.tile()
        setTextColor(ThemeManager.current.chipTextColors())
        compoundDrawableTintList = textColors
    }

    private fun iconFor(ext: String) = when (ext) {
        "zip" -> com.vails.core.R.drawable.ic_package
        "mp3", "m4a", "aac", "wav", "ogg", "opus", "flac" -> com.vails.core.R.drawable.ic_audio
        "jpg", "png", "webp", "gif" -> com.vails.core.R.drawable.ic_picture
        else -> com.vails.core.R.drawable.ic_play
    }

    private fun targetsFor(probe: ProbeResult?) =
        PresetCatalog.forMedia(probe?.group, probe?.ext.orEmpty(), PresetPacks.load(VailsFiles.packsDir(activity)))

    private fun tierFor(ext: String) =
        items.firstOrNull()?.probe?.let { CapabilityRouter.plan(it, ext, engines).tier } ?: ExecutionTier.NONE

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
        }, if (activity.resources.configuration.screenWidthDp < 360) 2 else if (choices.size == 4) 4 else 3, 92)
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

    private fun resizeSheet() {
        VailsInputSheet(activity, "Compress/Resize")
            .field("Sisi terpanjang px (kosong = asli)", options.resize["maxEdge"] ?: "1920")
            .field("Kualitas 1-100 (PNG diabaikan)", options.resize["quality"] ?: "80")
            .show { v ->
                val edge = v[0].trim()
                val q = v[1].trim().toIntOrNull()
                if (edge.isNotEmpty() && (edge.toIntOrNull() ?: 0) !in 16..16000) "Sisi harus 16-16000"
                else if (q == null || q !in 1..100) "Kualitas harus 1-100"
                else {
                    options = options.copy(resize = buildMap { if (edge.isNotEmpty()) put("maxEdge", edge); put("quality", q.toString()) })
                    refresh(); null
                }
            }
    }

    private fun <T> choiceSheet(title: String, choices: List<Pair<T, String>>, current: T, pick: (T) -> Unit) {
        VailsDialog.Builder(activity).setTitle(title)
            .setItems(choices.map { (if (it.first == current) "✓ " else "") + it.second }.toTypedArray(),
                DialogInterface.OnClickListener { _, which -> pick(choices[which].first); refresh() })
            .show()
    }

    private fun settingChip(setting: ConvertSetting): View {
        val o = options
        fun choice(title: String, choices: List<Pair<Int?, String>>, current: Int?, set: (Int?) -> ConvertOptions) =
            chip("$title: ${choices.first { it.first == current }.second}", current != choices.first().first) {
                choiceSheet(title, choices, current) { options = set(it) }
            }
        fun kbps(vararg values: Int) = listOf<Pair<Int?, String>>(null to "Otomatis") + values.map { it to "$it kbps" }
        return when (setting) {
            ConvertSetting.QUALITY -> chip("Kualitas: ${QUALITY_LABELS[o.quality]}", o.quality != ConvertOptions.BALANCED) {
                choiceSheet("Kualitas", QUALITY_LABELS.indices.map { it to QUALITY_LABELS[it] }, o.quality) { options = options.copy(quality = it) }
            }
            ConvertSetting.RESOLUTION -> choice("Resolusi",
                listOf(null to "Bawaan", 0 to "Asli", 1080 to "1080p", 720 to "720p", 480 to "480p"), o.maxHeight) { options.copy(maxHeight = it) }
            ConvertSetting.FPS -> choice("FPS", listOf(null to "Asli", 24 to "24", 30 to "30", 60 to "60"), o.fps) { options.copy(fps = it) }
            ConvertSetting.VIDEO_BITRATE -> choice("Bitrate video", kbps(1500, 2500, 5000, 8000), o.videoKbps) { options.copy(videoKbps = it) }
            ConvertSetting.AUDIO_BITRATE -> choice("Bitrate audio", kbps(96, 128, 192, 320), o.audioKbps) { options.copy(audioKbps = it) }
            ConvertSetting.NORMALIZE -> chip(if (o.normalize) "Normalize ✓" else "Normalize", o.normalize) {
                options = options.copy(normalize = !options.normalize); refresh()
            }
            ConvertSetting.RESIZE -> chip("Ukuran: ${o.resize["maxEdge"]?.let { "$it px" } ?: "Asli"}", o.resize.isNotEmpty()) { resizeSheet() }
            ConvertSetting.FILENAME -> chip(if (o.outName.isEmpty()) "Nama hasil" else "Nama: ${o.outName}", o.outName.isNotEmpty()) { nameSheet() }
            ConvertSetting.METADATA -> chip(if (o.keepMetadata) "Metadata: disimpan" else "Metadata: dibuang", o.keepMetadata) {
                options = options.copy(keepMetadata = !options.keepMetadata); refresh()
            }
        }
    }

    /** Hanya pengaturan yang dipakai engine untuk media dan target aktif yang ditampilkan. */
    private fun buildAdvanced() {
        val first = items.firstOrNull()?.probe
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        fun label(s: String) = box.addView(TextView(activity).apply {
            text = s; textSize = Tokens.TEXT_CAPTION; setTextColor(ThemeManager.current.colors.muted)
        })
        val ext = if (mode == ConversionMode.STUDIO) studio?.targetExt else preset.targetExt
        var settings = if (ext == null) emptySet() else ConvertOptions.supported(first?.group, ext, tierFor(ext))
        // Studio mengatur parameter lain di lembarnya sendiri.
        if (mode == ConversionMode.STUDIO) settings = settings.filter { it == ConvertSetting.FILENAME || it == ConvertSetting.METADATA }.toSet()
        if (first == null) label("Pilih media untuk melihat pengaturan.")
        else grid(box, settings.map(::settingChip), 2)

        val tools = ArrayList<View>()
        if (mode != ConversionMode.STUDIO && first?.group in listOf(MediaGroup.VIDEO, MediaGroup.AUDIO)) {
            tools += chip(if (clipIn != null || clipOut != null) "Trim ✓" else "Trim A-B", clipIn != null || clipOut != null) { trimSheet() }
        }
        if (first?.group == MediaGroup.PHOTO) tools += chip("Bake Redaksi", false) { mode = ConversionMode.STUDIO; refresh(); studioSheet() }
        if (first?.group == MediaGroup.ARCHIVE) tools += chip("Ekstrak", false) { openTree() }
        tools += chip("Handoff", false) { handoff() }
        tools += chip(if (allowBridge) "Termux ✓" else "Termux", allowBridge) { toggleBridge() }
        tools += chip("Impor hasil", false) { openFile(PICK_RESULT, "*/*") }
        label("Alat")
        grid(box, tools, 2)
        presetRow.addView(box)
        if (!toolsShown) { box.alpha = 0f; box.animate().alpha(1f).setDuration(180).start() }
    }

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
        VailsInputSheet(activity, "Nama hasil").field("Tanpa ekstensi (kosong = otomatis)", options.outName).show { v ->
            options = options.copy(outName = v[0].trim().substringBeforeLast('.')); refresh(); null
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
        text = label
        textSize = 14f
        gravity = Gravity.CENTER
        setPadding(Ui.dp(activity, 14), Ui.dp(activity, 8), Ui.dp(activity, 14), Ui.dp(activity, 8))
        applyState(if (on) UiState.SELECTED else UiState.NORMAL)
        setOnClickListener { click() }
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { setMargins(0, Ui.dp(activity, 6), Ui.dp(activity, 6), Ui.dp(activity, 6)) }
    }

    /** Segarkan isi; baris hanya diikat ulang bila tanda tangannya berubah (anti-blink). */
    private fun refresh() {
        if (!::presetRow.isInitialized || !::list.isInitialized) return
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

        presetRow.addView(chip(if (showOptions) "Pengaturan Lanjutan ▴" else "Pengaturan Lanjutan ▾", false) { showOptions = !showOptions; refresh() }, LinearLayout.LayoutParams(-1, Ui.dp(activity, Tokens.TOUCH)))
        val engine = EngineAvailability.check(activity).status
        if (engine == EngineStatus.INSTALLED) probeEngine()
        if (showOptions) buildAdvanced()
        toolsShown = showOptions
        header.refreshEngine(testing = probing)
        header.setExtra("Native & ZIP tetap bisa".takeIf { engine != EngineStatus.READY && engine != EngineStatus.INSTALLED })

        val busy = runner != null
        val shown = items.firstOrNull()
        preview.visibility = if (shown == null) View.GONE else View.VISIBLE
        preview.imageTintList = if (shown?.thumb != null) null else android.content.res.ColorStateList.valueOf(ThemeManager.current.colors.primary)
        if (shown?.thumb != null) preview.setImageBitmap(shown.thumb)
        else if (shown != null) preview.setImageResource(iconFor(shown.name.substringAfterLast('.', "").lowercase()))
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
        // Aksi sekunder: kecil di kanan supaya tidak menyaingi tombol utama.
        controls.addView(action("Salin Log", false) { copyLog() }.apply {
            textSize = 12f
            background = ThemeManager.current.navItem()
            layoutParams = LinearLayout.LayoutParams(-2, Ui.dp(activity, 40)).apply { gravity = Gravity.END }
        })
        adapter.notifyDataSetChanged()
    }

    private fun action(label: String, main: Boolean, click: () -> Unit) = chip(label, main, click)

    private fun itemSheet(item: Item) {
        VailsDialog.Builder(activity).setTitle(com.vails.core.ui.Redaction.name(activity, item.name))
            .setItems(arrayOf("Konversi berkas ini lagi", "Hapus dari antrean"), DialogInterface.OnClickListener { _, which ->
                if (runner != null) return@OnClickListener
                if (which == 0) retry(item) else removeItem(item)
            }).show()
    }

    private fun removeItem(item: Item) {
        if (runner != null) return
        items.remove(item); selected.remove(item.id); refresh()
    }

    private fun retry(item: Item) {
        retryOnly = item.id; convert(); retryOnly = null
    }

    /** Satu berkas sudah tampil di kartu media; antrean baru muncul setelah dikonversi. */
    private fun queued() = items.size > 1 || items.firstOrNull()?.target != null

    private inner class ItemAdapter : BaseAdapter() {
        override fun getCount() = if (queued()) items.size + (if (table) 1 else 0) else 0
        override fun getItem(p: Int) = items.getOrNull(p - if (table) 1 else 0)
        override fun getItemId(p: Int) = if (table && p == 0) 0L else items[p - if (table) 1 else 0].id
        override fun getViewTypeCount() = 3
        override fun getItemViewType(p: Int) = if (!table) 0 else if (p == 0) 1 else 2
        override fun hasStableIds() = true

        override fun getView(p: Int, convert: View?, parent: ViewGroup): View {
            val t = ThemeManager.current
            val item = getItem(p)
            val index = p - if (table) 1 else 0
            val target = item?.target ?: if (mode == ConversionMode.STUDIO) studio?.targetExt ?: "?" else preset.targetExt
            val picked = item != null && mode == ConversionMode.BATCH && item.id in selected
            val sig = "${item?.id}|${item?.state}|${item?.line}|${item?.thumb != null}|$table|$index|$target|$picked|${runner != null}|${System.identityHashCode(t)}"
            if (convert != null && convert.tag == sig) return convert
            val view = if (table) tableRow(convert as? TextView, item, index) else
                ((convert as? QueueCard) ?: QueueCard(activity)).also { card ->
                    val row = item!!
                    val status = QueueStatus.of(row.state)
                    val idle = runner == null
                    card.background = cached("card") { it.card(Tokens.RADIUS_CARD.toFloat()) }
                    card.bind(
                        (if (picked) "✓ " else "") + com.vails.core.ui.Redaction.name(activity, row.name),
                        QueueText.formats(row.name, target), status, row.line, row.thumb,
                        iconFor(row.name.substringAfterLast('.', "").lowercase()),
                        if (idle) ({ retry(row) }) else null,
                        if (idle) ({ removeItem(row) }) else null,
                    )
                }
            view.tag = sig
            return view
        }

        private fun tableRow(recycled: TextView?, item: Item?, index: Int): TextView {
            val tv = recycled ?: TextView(activity).apply {
                textSize = Tokens.TEXT_CAPTION
                val pad = Ui.dp(activity, Tokens.SPACE_M)
                setPadding(pad, pad, pad, pad)
            }
            tv.setTextColor(ThemeManager.current.colors.onBackground)
            if (item == null) {
                tv.text = "Berkas | Jenis | Status"
                tv.background = cached("th") { it.tableHeader() }
            } else {
                val kind = item.probe?.group?.name?.lowercase() ?: "…"
                val mark = if (mode == ConversionMode.BATCH && item.id in selected) "✓ " else ""
                tv.text = "$mark${com.vails.core.ui.Redaction.name(activity, item.name)} | $kind | ${QueueStatus.of(item.state).label}"
                tv.background = cached("tr${index % 2}${index == items.size - 1}") { it.tableRow(index, index == items.size - 1) }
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
        val group = items.first().probe?.group
        // Pengaturan bergantung pada jenis media, jadi tunggu pemeriksaan selesai.
        if (group == null && preset.targetExt != "zip") { VailsToast.show(activity, "Memeriksa media…", Severity.INFO); return }
        val p = if (mode == ConversionMode.STUDIO) studio ?: run { studioSheet(); return }
            else options.apply(preset, group, tierFor(preset.targetExt))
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
        val named = if (options.outName.isNotEmpty() && targets.size == 1) p.copy(params = p.params + ("outName" to options.outName)) else p
        val request = try {
            ConversionRequest(targets.map { ConversionInput(it.uri, it.name, it.assetId) }, named, clipIn, clipOut, bakeRedaction = "redact" in p.params,
                stripMetadata = options.stripMetadata(group, p.targetExt, tierFor(p.targetExt)))
        } catch (e: IllegalArgumentException) { VailsToast.show(activity, e.message ?: "Permintaan tidak valid", Severity.DANGER); return }
        targets.forEach { it.state = JobState.QUEUED; it.line = ""; it.target = p.targetExt }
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

    companion object { private val QUALITY_LABELS = listOf("Ringan", "Seimbang", "Tinggi"); private const val PICK = 71; private const val PICK_TREE = 74; private const val PICK_RESULT = 73 }
}
