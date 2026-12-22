package com.vails.features.converter.ui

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
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Layar Converter: header + badge kapabilitas, 3 mode preset, antrean (Kartu/Tabel), aksi akhir. */
class ConverterActivity : Activity() {
    private class Item(val id: Long, val uri: Uri, val name: String, val assetId: String?) {
        var probe: ProbeResult? = null
        var state: JobState = JobState.QUEUED
        var line = ""
    }

    private val ui = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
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
    private var runner: ConversionRunner? = null
    private var results: List<ConversionResult> = emptyList()

    private lateinit var content: LinearLayout
    private lateinit var presetRow: LinearLayout
    private lateinit var engineText: TextView
    private lateinit var list: ListView
    private lateinit var status: TextView
    private lateinit var post: LinearLayout
    private lateinit var controls: LinearLayout
    private val adapter = ItemAdapter()

    // Cache Drawable per tema: tidak dibuat ulang saat bind/fling.
    private var cacheOwner: ThemeApplier? = null
    private val drawables = HashMap<String, Drawable>()
    private fun cached(key: String, make: (ThemeApplier) -> Drawable): Drawable {
        val t = ThemeManager.current
        if (cacheOwner !== t) { drawables.clear(); cacheOwner = t }
        return drawables.getOrPut(key) { make(t) }.constantState?.newDrawable()?.mutate() ?: make(t)
    }

    private val engines get() = EngineState(
        ffmpegInstalled = FfmpegRuntime.usable(this),
        bridgeAllowed = allowBridge,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; val p = Ui.dp(this@ConverterActivity, 14); setPadding(p, p, p, p) }
        setContentView(content)
        intake(intent)
        ThemeManager.bind(this, content) { build() }
    }

    private val engineChanged: () -> Unit = { refresh() }
    private var probing = false

    /** Uji muat di latar; chip diperbarui begitu hasilnya ada. */
    private fun probeEngine() {
        if (probing) return
        probing = true
        val app = applicationContext
        Thread {
            EngineAvailability.probe(app)
            ui.post { probing = false; if (!isDestroyed) refresh() }
        }.start()
    }

    private fun engineSheet() {
        val r = EngineAvailability.check(this)
        val message = when (r.status) {
            EngineStatus.READY -> "Pustaka termuat. Konversi FFmpeg dijalankan di perangkat."
            EngineStatus.INSTALLED -> "Sedang diuji muat…"
            EngineStatus.NOT_INSTALLED -> "Pasang lewat menu Impor Paket."
            EngineStatus.NEEDS_UPDATE, EngineStatus.BROKEN -> "${r.detail ?: r.status.label}. Pasang ulang lewat Impor Paket."
            EngineStatus.INSTALLED_BLOCKED_BY_OS -> "${r.detail}\n\nAlternatif: aktifkan Termux Bridge (docs/BRIDGE.md), atau bangun APK dengan AAR FFmpegKit sebagai dependensi."
        }
        val dialog = VailsDialog.Builder(this).setTitle("FFmpeg · ${r.status.label}").setMessage(message)
            .setNegativeButton("Tutup", null)
            .setNeutralButton("Salin Log Tersensor") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Diagnostik Vails", EngineAvailability.diagnostics(this)))
                VailsToast.show(this, "Log tersensor disalin", Severity.SUCCESS)
            }
        if (r.status == EngineStatus.INSTALLED_BLOCKED_BY_OS) {
            dialog.setPositiveButton("Pakai Termux") { _, _ -> if (!allowBridge) toggleBridge() }
        }
        dialog.show()
    }

    override fun onStart() { super.onStart(); ModuleRouter.addEngineListener(engineChanged); refresh() }
    override fun onStop() { ModuleRouter.removeEngineListener(engineChanged); super.onStop() }

    override fun onDestroy() { runner?.control?.cancel(); worker.shutdown(); super.onDestroy() }

    // ---- Intake ----------------------------------------------------------------------------

    private fun intake(i: Intent) {
        val params = i.getBundleExtra("params")
        val ids = params?.getString(ConverterParams.ASSET_IDS)?.split(',').orEmpty()
        clipIn = params?.getString(ConverterParams.CLIP_IN_MS)?.toLongOrNull()
        clipOut = params?.getString(ConverterParams.CLIP_OUT_MS)?.toLongOrNull()
        params?.getString(ConverterParams.PRESET_ID)?.let { id -> ConversionPreset.QUICK.firstOrNull { it.id == id }?.let { preset = it } }
        val uris = ArrayList<Uri>()
        i.data?.let { uris += it }
        i.clipData?.let { c -> for (n in 0 until c.itemCount) c.getItemAt(n).uri?.let { uris += it } }
        uris.forEachIndexed { n, uri -> addItem(uri, ids.getOrNull(n)?.takeIf { it.isNotBlank() }) }
    }

    private fun addItem(uri: Uri, assetId: String?) {
        if (items.any { it.uri == uri }) return
        val title = assetId?.let { com.vails.contract.ModuleRouter.defaultAssetResolver?.resolve(it)?.title }
        val name = title ?: queryName(uri)
        val item = Item(nextId++, uri, name, assetId)
        items += item
        worker.execute {
            val p = MediaProbe.probe(this, uri, name, withHash = false)
            ui.post { item.probe = p; item.line = ""; refresh() }
        }
    }

    private fun queryName(uri: Uri): String = try {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    } catch (e: Exception) { null } ?: uri.lastPathSegment ?: "berkas"

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == PICK_RESULT && resultCode == RESULT_OK) {
            data?.data?.let { u -> background("Mengimpor…") { ResultImporter.import(this, u, queryName(u)) } }
            return
        }
        if (requestCode != PICK || resultCode != RESULT_OK || data == null) return
        val picked = ArrayList<Uri>()
        data.data?.let { picked += it }
        data.clipData?.let { c -> for (n in 0 until c.itemCount) c.getItemAt(n).uri?.let { picked += it } }
        picked.forEach { u ->
            try { contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (e: Exception) { }
            addItem(u, null)
        }
        refresh()
    }

    // ---- Tampilan ---------------------------------------------------------------------------

    private fun build() {
        val t = ThemeManager.current
        val c = t.colors
        content.removeAllViews()
        fun text(s: String, size: Float, color: Int) = TextView(this).apply { text = s; textSize = size; setTextColor(color) }

        content.addView(text("V · CONVERTER", 20f, c.onBackground).apply {
            gravity = Gravity.CENTER
            background = cached("dome") { it.domeDrawable() }
        }, LinearLayout.LayoutParams(-1, Ui.dp(this, 72)))
        status = text("", 12f, c.muted).also { content.addView(it) }

        val engineBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        engineText = text("", 13f, c.onBackground)
        engineBar.addView(engineText, LinearLayout.LayoutParams(0, -2, 1f))
        engineBar.addView(chip("Perbaiki / Diagnostik", false) { Ui.report(this, ModuleRouter(this).openPackageManager()) })
        content.addView(engineBar)

        val modes = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        ConversionMode.values().forEach { m ->
            modes.addView(chip(m.name.lowercase().replaceFirstChar { it.uppercase() }, m == mode) { mode = m; if (m != ConversionMode.STUDIO) studio = null; build() })
        }
        content.addView(modes)
        presetRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        content.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(presetRow) })

        list = ListView(this).apply { divider = null; adapter = this@ConverterActivity.adapter; setOnScrollListener(null) }
        list.setOnItemClickListener { _, _, pos, _ ->
            val item = adapter.getItem(pos)
            if (mode == ConversionMode.BATCH && runner == null && item != null) {
                if (!selected.remove(item.id)) selected.add(item.id)
                adapter.notifyDataSetChanged()
            }
        }
        content.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))

        controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        content.addView(controls)
        post = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; visibility = View.GONE }
        content.addView(post)
        refresh()
    }

    private fun chip(label: String, on: Boolean, click: () -> Unit) = TextView(this).apply {
        val t = ThemeManager.current
        text = label
        textSize = 14f
        gravity = Gravity.CENTER
        setPadding(Ui.dp(this@ConverterActivity, 14), Ui.dp(this@ConverterActivity, 8), Ui.dp(this@ConverterActivity, 14), Ui.dp(this@ConverterActivity, 8))
        background = if (on) android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(t.colors.primary, t.colors.accent))
            .apply { cornerRadius = Ui.dp(this@ConverterActivity, 20).toFloat() } else cached("chip") { it.chip() }
        setTextColor(if (on) t.colors.onPrimary else t.colors.onBackground)
        setOnClickListener { click() }
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { setMargins(0, Ui.dp(this@ConverterActivity, 6), Ui.dp(this@ConverterActivity, 6), Ui.dp(this@ConverterActivity, 6)) }
    }

    /** Segarkan isi; baris hanya diikat ulang bila tanda tangannya berubah (anti-blink). */
    private fun refresh() {
        if (!::presetRow.isInitialized || !::list.isInitialized) return
        val first = items.firstOrNull()?.probe
        presetRow.removeAllViews()
        val choices = if (mode == ConversionMode.STUDIO) emptyList() else ConversionPreset.QUICK
        choices.forEach { p ->
            val badge = first?.let { CapabilityRouter.plan(it, p.targetExt, engines).capability.label }
            presetRow.addView(chip(p.label + (badge?.let { " · $it" } ?: ""), p == preset) { preset = p; refresh() })
        }
        if (mode == ConversionMode.STUDIO) presetRow.addView(chip(studio?.let { "Studio · ${it.targetExt}" } ?: "Atur Studio…", studio != null) { studioSheet() })
        if (mode == ConversionMode.BATCH) presetRow.addView(chip(if (table) "Tabel" else "Kartu", false) { table = !table; adapter.notifyDataSetChanged(); refresh() })
        presetRow.addView(chip("+ Berkas", false) { pick() })
        presetRow.addView(chip("Dari Library", false) { librarySheet() })
        presetRow.addView(chip("Handoff", false) { handoff() })
        presetRow.addView(chip(if (allowBridge) "Termux ✓" else "Termux", allowBridge) { toggleBridge() })
        presetRow.addView(chip("Impor hasil", false) { openFile(PICK_RESULT, "*/*") })
        val engine = EngineAvailability.check(this).status
        if (engine == EngineStatus.INSTALLED) probeEngine()
        val mark = when (engine) {
            EngineStatus.READY -> "✓"
            EngineStatus.INSTALLED -> "…"
            EngineStatus.NOT_INSTALLED -> "✗"
            else -> "!"
        }
        presetRow.addView(chip("FFmpeg $mark", false) { engineSheet() })
        engineText.text = when (engine) {
            EngineStatus.READY -> "Mesin: FFmpeg Aktif"
            EngineStatus.INSTALLED -> "Mesin: menguji FFmpeg…"
            EngineStatus.NOT_INSTALLED -> "Mesin: Perlu Modul · Native & ZIP tetap bisa"
            else -> "Mesin: Fallback Native-ZIP · ${engine.label}"
        }

        val busy = runner != null
        status.text = "${items.size} berkas · ${if (busy) "berjalan" else "siap"}"
        controls.removeAllViews()
        if (!busy) controls.addView(action("Mulai", true) { start() })
        else {
            val paused = runner?.control?.isPaused == true
            controls.addView(action(if (paused) "Lanjut" else "Jeda", false) { runner?.control?.let { if (it.isPaused) it.resume() else it.pause() }; refresh() })
            controls.addView(action("Batal", false) { runner?.control?.cancel() })
        }
        controls.addView(action("Salin Log", false) { copyLog() })
        adapter.notifyDataSetChanged()
    }

    private fun action(label: String, main: Boolean, click: () -> Unit) = chip(label, main, click)

    private inner class ItemAdapter : BaseAdapter() {
        private val sigs = HashMap<Long, String>()
        override fun getCount() = items.size + if (table) 1 else 0
        override fun getItem(p: Int) = items.getOrNull(p - if (table) 1 else 0)
        override fun getItemId(p: Int) = if (table && p == 0) 0L else items[p - if (table) 1 else 0].id
        override fun getViewTypeCount() = 2
        override fun getItemViewType(p: Int) = if (table && p == 0) 1 else 0
        override fun hasStableIds() = true

        override fun getView(p: Int, convert: View?, parent: ViewGroup): View {
            val t = ThemeManager.current
            val c = t.colors
            val tv = (convert as? TextView) ?: TextView(this@ConverterActivity).apply {
                textSize = 13f
                val pad = Ui.dp(this@ConverterActivity, 12)
                setPadding(pad, pad, pad, pad)
            }
            val item = getItem(p)
            val index = p - if (table) 1 else 0
            val sig = if (item == null) "head|$table|${System.identityHashCode(t)}" else
                "${item.id}|${item.state}|${item.line}|${item.probe?.group}|$table|$index|${mode == ConversionMode.BATCH && item.id in selected}|${System.identityHashCode(t)}"
            if (tv.tag == sig) return tv
            tv.tag = sig
            if (item == null) {
                tv.text = "Berkas | Jenis | Status"
                tv.setTextColor(c.onBackground)
                tv.background = cached("th") { it.tableHeader() }
            } else {
                val kind = item.probe?.group?.name?.lowercase() ?: "…"
                val size = item.probe?.let { " · ${it.sizeBytes / 1024} KB" } ?: ""
                tv.text = if (table) "${item.name} | $kind | ${item.state.name.lowercase()}"
                else "${item.name}\n$kind$size · ${item.state.name.lowercase()}${if (item.line.isNotEmpty()) "\n${item.line}" else ""}"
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
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), PICK)
    }

    private fun toggleBridge() {
        if (allowBridge) { allowBridge = false; refresh(); return }
        BridgeEngine.bridge(this).unavailableReason()?.let { VailsToast.show(this, it, Severity.DANGER); return }
        VailsConfirmSheet(this, "Izinkan worker Termux?",
            "Dipakai untuk berkas sangat besar atau bila FFmpeg tidak ada. Salinan asli (termasuk metadata) ditaruh di folder Bridge sampai selesai. Folder harus di penyimpanan bersama (atur di Settings) dan worker harus berjalan.",
            "Izinkan") { allowBridge = true; refresh() }.show()
    }

    /** Ikat ulang hanya baris yang berubah dan sedang terlihat. */
    private fun updateRow(item: Item) {
        val pos = items.indexOf(item) + if (table) 1 else 0
        val child = list.getChildAt(pos - list.firstVisiblePosition) ?: return
        adapter.getView(pos, child, list)
    }

    private fun openFile(code: Int, type: String) {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type), code)
    }

    private fun librarySheet() {
        val assets = ConverterHostRegistry.host?.recentAssets(20).orEmpty()
        if (assets.isEmpty()) { VailsToast.show(this, "Library masih kosong", Severity.INFO); return }
        val labels = listOf("Semua (${assets.size} terbaru)") + assets.map { it.title }
        VailsDialog.Builder(this).setTitle("Dari Library")
            .setItems(labels.toTypedArray(), DialogInterface.OnClickListener { _, which ->
                val chosen = if (which == 0) assets else listOf(assets[which - 1])
                chosen.forEach { addItem(Uri.parse(it.uri), it.id) }
                refresh()
            }).show()
    }

    /** Kirim berkas asli ke aplikasi pilihan pengguna; hanya setelah konfirmasi. */
    private fun handoff() {
        val chosen = if (mode == ConversionMode.BATCH && selected.isNotEmpty()) items.filter { it.id in selected } else items.toList()
        if (chosen.isEmpty()) { VailsToast.show(this, "Pilih berkas dulu", Severity.WARNING); return }
        VailsConfirmSheet(this, "Handoff ke aplikasi luar?",
            "${chosen.size} berkas asli dikirim apa adanya, termasuk metadata (lokasi/EXIF) dan tanpa redaksi.", "Kirim") {
            val uris = ArrayList(chosen.map { it.uri })
            val send = Intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*")
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            send.clipData = ClipData.newRawUri("vails", uris.first()).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
            try { startActivity(Intent.createChooser(send, "Handoff")) }
            catch (e: Exception) { VailsToast.show(this, "Tidak ada aplikasi penerima", Severity.DANGER) }
        }.show()
    }

    private fun background(label: String, work: () -> String) {
        VailsToast.show(this, label, Severity.INFO)
        worker.execute { val msg = work(); ui.post { VailsToast.show(this, msg, if (msg.startsWith("Ditolak")) Severity.DANGER else Severity.SUCCESS); refresh() } }
    }

    private fun studioSheet() {
        val s = studio
        VailsInputSheet(this, "Studio")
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

    private fun start() {
        if (items.isEmpty()) { VailsToast.show(this, "Pilih berkas dulu", Severity.WARNING); return }
        val p = if (mode == ConversionMode.STUDIO) studio ?: run { studioSheet(); return } else preset
        val targets = if (mode == ConversionMode.BATCH && selected.isNotEmpty()) items.filter { it.id in selected } else items.toList()
        // Jangan pernah mengekspor tanpa redaksi/watermark yang diminta.
        val edits = listOf("redact", "crop", "rotate", "watermark").any { it in p.params }
        if (edits && (p.targetExt !in listOf("jpg", "jpeg", "png", "webp") || targets.any { it.probe?.group != MediaGroup.PHOTO })) {
            VailsToast.show(this, "Edit foto hanya untuk masukan dan hasil foto", Severity.DANGER); return
        }
        val request = try {
            ConversionRequest(targets.map { ConversionInput(it.uri, it.name, it.assetId) }, p, clipIn, clipOut, bakeRedaction = "redact" in p.params)
        } catch (e: IllegalArgumentException) { VailsToast.show(this, e.message ?: "Permintaan tidak valid", Severity.DANGER); return }
        items.forEach { it.state = JobState.QUEUED; it.line = "" }
        logLines.clear(); post.visibility = View.GONE
        val r = ConversionRunner(this).also { runner = it }
        r.onDuplicate = ::askDuplicate
        refresh()
        worker.execute {
            val out = r.run(request, engines) { e -> ui.post { onTrace(e, p, targets) } }
            ui.post { results = out; runner = null; finished(out) }
        }
    }

    private fun onTrace(e: JobEvent, p: ConversionPreset, batch: List<Item>) {
        val hit = if (p.targetExt == "zip") batch else listOfNotNull(batch.getOrNull(e.jobIndex))
        hit.forEach { it.state = e.state; it.line = e.line; updateRow(it) }
        logLines += "[${e.state.name}] ${e.line}"
    }

    /** Dipanggil dari thread kerja; menunggu pilihan pengguna (batas 2 menit → pakai yang ada). */
    private fun askDuplicate(existingId: String): DuplicateChoice {
        val latch = CountDownLatch(1)
        var choice = DuplicateChoice.REUSE_EXISTING
        ui.post {
            val labels = DuplicateChoice.values()
            VailsDialog.Builder(this).setTitle("Hasil sudah ada")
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
        VailsToast.show(this, "$ok selesai, $bad gagal", if (bad == 0) Severity.SUCCESS else Severity.WARNING)
        refresh()
        val good = out.filterIsInstance<ConversionResult.Success>()
        post.removeAllViews()
        if (good.isNotEmpty()) {
            val assetId = good.lastOrNull { it.assetId != null }?.assetId
            val router = ModuleRouter(this)
            post.addView(action("Buka di Viewer", false) { assetId?.let { Ui.report(this, router.openAsset(it)) } ?: noAsset() })
            post.addView(action("Catatan", false) { assetId?.let { Ui.report(this, router.openNotesFor(it)) } ?: noAsset() })
            post.addView(action("Export Bundle", false) { bundleOutputs(good) })
            post.addView(action("Bagikan", false) { share(good) })
            post.visibility = View.VISIBLE
        }
    }

    private fun noAsset() = VailsToast.show(this, "Hasil ini bukan aset media; gunakan Bagikan", Severity.INFO)

    private fun bundleOutputs(good: List<ConversionResult.Success>) {
        val uris = good.flatMap { it.outputUris }
        items.clear(); selected.clear()
        uris.forEach { addItem(it, null) }
        preset = ConversionPreset.BUNDLE_ZIP; mode = ConversionMode.QUICK
        ui.postDelayed({ start() }, 300)
    }

    private fun share(good: List<ConversionResult.Success>) {
        val uris = ArrayList(good.flatMap { it.outputUris })
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*").putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, "Bagikan hasil"))
    }

    /** Log sudah disensor (URL/handle) oleh runner sebelum sampai ke sini. */
    private fun copyLog() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Log Converter", logLines.joinToString("\n")))
        VailsToast.show(this, "Log tersensor disalin", Severity.SUCCESS)
    }

    companion object { private const val PICK = 71; private const val PICK_RESULT = 73 }
}
