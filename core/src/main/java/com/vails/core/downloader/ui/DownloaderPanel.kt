package com.vails.core.downloader.ui

import com.vails.core.ui.Severity
import com.vails.core.ui.VailsDialog
import com.vails.core.ui.VailsToast
import com.vails.core.ui.VailsInputSheet
import com.vails.core.ui.Redaction
import com.vails.core.library.AssetFiles
import com.vails.core.ui.VailsSheet
import com.vails.contract.ModuleActions
import com.vails.contract.ModulePayload
import com.vails.contract.ModuleId
import android.view.ViewGroup
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.text.Editable
import android.text.TextWatcher
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import com.vails.contract.RedactionOptions
import com.vails.contract.VailsFiles
import com.vails.core.downloader.NetPrefs
import com.vails.core.export.ExportBundle
import android.content.res.ColorStateList
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import com.vails.contract.LogSanitizer
import com.vails.contract.ModuleResult
import com.vails.contract.ModuleRouter
import com.vails.core.R
import com.vails.core.downloader.BatchUrls
import com.vails.core.downloader.ChainTrace
import com.vails.core.downloader.DownloadMime
import com.vails.core.downloader.DownloadDraft
import com.vails.core.downloader.exec.FallbackLauncher
import com.vails.core.downloader.DownloadEngine
import com.vails.core.downloader.DownloadEntry
import com.vails.core.downloader.DownloadStatus
import com.vails.core.downloader.DownloadSummary
import com.vails.core.downloader.UrlRules
import com.vails.core.diag.DiagLog
import com.vails.core.downloader.DownloadTarget
import com.vails.core.downloader.QueuePrefs
import com.vails.core.downloader.StartRules
import com.vails.core.downloader.NameTemplate
import com.vails.core.downloader.DownloaderUiState
import com.vails.core.downloader.engine.AddResult
import com.vails.core.downloader.engine.QueueStore
import com.vails.core.downloader.engine.DownloadScheduler
import com.vails.core.downloader.exec.OutputDispatcher
import com.vails.core.library.DuplicateMatch
import com.vails.core.library.DuplicateReason
import com.vails.core.library.Library
import com.vails.core.notes.ui.NotesScreen
import com.vails.core.recovery.Recovery
import com.vails.core.theme.ThemeManager
import com.vails.core.ui.Ui
import java.net.URI

/**
 * Isi modul Downloader (input URL, chip target, toggle SHA-256, tombol Queue, tabel antrean).
 * Dipakai oleh beranda ([com.vails.core.MainActivity]) dan [DownloaderScreen].
 *
 * Lapisan: panel ini HANYA UI. Ia membaca [QueueStore] dan memerintah [DownloadScheduler]; tidak ada jaringan,
 * berkas, atau hash di sini. Membuka hasil ke Viewer lewat [OutputDispatcher] -> [ModuleRouter].
 * Panel mengikuti SurfaceTokens tema aktif (zebra/border/header lewat ThemeApplier).
 *
 * Siklus hidup: Activity memanggil [attach] di onResume dan [detach] di onPause.
 */
class DownloaderPanel(
    private val activity: Activity,
    private val router: ModuleRouter,
    private val onQueueChanged: (List<DownloadEntry>) -> Unit = {},
) {
    val root: View = LayoutInflater.from(activity).inflate(R.layout.view_downloader_panel, null, false)

    private val engine = DownloadEngine.get(activity)
    private val store: QueueStore get() = engine.store
    private val scheduler: DownloadScheduler get() = engine.scheduler
    private val dispatcher = OutputDispatcher(activity, router)
    private val prefs = DownloadPrefs(activity)
    private val queuePrefs = QueuePrefs(activity)
    private var query = ""
    // Dideklarasikan sebelum `init`, karena `init` memakainya.
    private var header: com.vails.core.ui.ModuleHeader? = null
    private var filter = QueueFilter.ALL

    private enum class QueueFilter(val label: String) { ALL("Semua"), ACTIVE("Aktif"), DONE("Selesai"), FAILED("Gagal") }
    private val fileTools = FileTools(activity) { moveToTrash(it) }
    private val inflater = LayoutInflater.from(activity)
    private val main = Handler(Looper.getMainLooper())

    private val etUrl: EditText = root.findViewById(R.id.etUrl)
    private val etSha: EditText = root.findViewById(R.id.etSha)
    private val swSha: Switch = root.findViewById(R.id.swSha)
    private val swAutoOpen: Switch = root.findViewById(R.id.swAutoOpen)
    private val selSource: InfiniteSelectorView = root.findViewById(R.id.selSource)
    private val selTarget: InfiniteSelectorView = root.findViewById(R.id.selTarget)
    private val btnUrlAction: ImageView = root.findViewById(R.id.btnUrlAction)
    private val morePanel: View = root.findViewById(R.id.morePanel)
    private var moreOpen = false
    private var sourceIndex = 0
    private val queueContainer: LinearLayout = root.findViewById(R.id.queueContainer)
    private val tvEmpty: TextView = root.findViewById(R.id.tvQueueEmpty)
    private val tvCount: TextView = root.findViewById(R.id.tvQueueCount)
    private val tvState: TextView = root.findViewById(R.id.tvQueueState)
    private val tvClear: TextView = root.findViewById(R.id.tvClearFinished)
    private val queueTable: View = root.findViewById(R.id.queueTable)

    private val theme get() = ThemeManager.current

    private val chipsSource: LinearLayout = root.findViewById<LinearLayout>(R.id.chipsSource)
        .also { FullBleed.apply(root.findViewById<View>(R.id.queueTable)) }
    private var target = DownloadTarget.AUTO
    private var latest: List<DownloadEntry> = emptyList()
    private var lastSignature: String? = null
    private var pendingRender = false
    private var unsubscribeStore: (() -> Unit)? = null
    private var unsubscribeFinish: (() -> Unit)? = null
    private val holders = LinkedHashMap<String, RowHolder>()
    /** Baris yang sedang menutup. WAJIB dideklarasikan sebelum `init`, karena `init` memanggil render(). */
    private val leaving = HashSet<View>()

    private class RowHolder(val view: View) {
        val name: TextView = view.findViewById(R.id.tvName)
        val meta: TextView = view.findViewById(R.id.tvMeta)
        val state: TextView = view.findViewById(R.id.tvStatus)
        val dot: ImageView = view.findViewById(R.id.imgStatus)
        val action: TextView = view.findViewById(R.id.btnAction)
        val info: ImageView = view.findViewById(R.id.btnInfo)
        val more: View = view.findViewById(R.id.btnMore)
        val thumb: ImageView = view.findViewById(R.id.imgThumb)
        val thumbText: TextView = view.findViewById(R.id.tvThumb)
        val note: TextView = view.findViewById(R.id.btnNote)
        val wave: WaveView = view.findViewById(R.id.waveView)
        var status: DownloadStatus? = null
    }

    private val renderRunnable = Runnable {
        pendingRender = false
        Recovery.guard("downloader", "render antrean") { render(latest) }
    }

    init {
        selTarget.onSelected = { target = DownloadTarget.values()[it] }
        selSource.onSelected = { sourceIndex = it }
        selSource.onActivate = { toggleSource(it) }
        buildTargetSelector()
        buildSourceBadges()
        swAutoOpen.isChecked = prefs.autoOpen
        swAutoOpen.setOnCheckedChangeListener { _, on -> prefs.autoOpen = on }
        swSha.setOnCheckedChangeListener { _, on ->
            reveal(etSha, on)
            updateMoreTitle()
            if (on) etSha.requestFocus()
        }
        root.findViewById<View>(R.id.moreHeader).setOnClickListener { setMore(!moreOpen) }
        btnUrlAction.setOnClickListener {
            if (etUrl.text.isEmpty()) pasteFromClipboard(focus = false) else etUrl.text.clear()
        }
        etUrl.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = updateUrlAction()
            override fun afterTextChanged(s: Editable?) = Unit
        })
        updateUrlAction()
        updateMoreTitle()
        root.findViewById<View>(R.id.btnQueue).setOnClickListener { onQueue() }
        styleSend()
        tvClear.setOnClickListener {
            val n = scheduler.clearFinished()
            if (n > 0) toast("$n item dibersihkan")
        }
        etUrl.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                onQueue()
                true
            } else {
                false
            }
        }
        latest = store.list()
        buildHeader()
        render(latest)
    }

    /** Dibuat ulang saat tema berganti. Nama modul sudah ada di header layar, jadi tanpa judul. */
    private fun buildHeader() {
        val box = root as LinearLayout
        header?.let { box.removeView(it) }
        header = com.vails.core.ui.ModuleHeader(activity, R.drawable.ic_download, null, "Unduh media dari tautan.",
            { activity.filesDir }, ::showHeaderMenu).also {
            box.addView(it, 0, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Ui.dp(activity, 12) })
        }
    }

    // ------------------------------------------------------------------ siklus hidup

    /** Mulai mengikuti antrean (idempoten). Dipanggil dari onResume Activity. */
    fun attach() {
        if (unsubscribeStore != null) return
        unsubscribeStore = store.addListener { entries ->
            main.post {
                latest = entries
                scheduleRender()
            }
        }
        unsubscribeFinish = scheduler.addFinishListener { e -> main.post { onFinished(e) } }
        buildSourceBadges() // pengaturan bisa berubah di layar Settings
        latest = store.list()
        render(latest)
    }

    /** Berhenti mengikuti (unduhan tetap berjalan di engine). Dipanggil dari onPause Activity. */
    fun detach() {
        unsubscribeStore?.invoke()
        unsubscribeStore = null
        unsubscribeFinish?.invoke()
        unsubscribeFinish = null
        main.removeCallbacks(renderRunnable)
        pendingRender = false
    }

    /** Tempel tautan https dari clipboard ke kolom URL (tombol Tempel & pintasan Paste URL). */
    fun pasteFromClipboard(focus: Boolean) {
        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = cm.primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)
            ?.coerceToText(activity)
            ?.toString()
            .orEmpty()
        val many = BatchUrls.parse(text)
        val url = if (many.size > 1) many.joinToString("\n") else com.vails.core.downloader.UrlClassifier.extractUrl(text)
        if (url == null) {
            toast("Clipboard tidak berisi tautan")
            return
        }
        etUrl.setText(url)
        etUrl.setSelection(etUrl.text.length)
        if (focus) etUrl.requestFocus()
        if (!url.startsWith("https://", ignoreCase = true)) toast("Hanya tautan https:// yang bisa diantrekan")
    }

    /** Muat ulang dari store sekarang juga. */
    fun refresh() {
        latest = store.list()
        render(latest)
    }

    /** Tema berubah: tag `vt:*` sudah diterapkan binder; bangun ulang bagian dinamis (chip & tabel). */
    fun onThemeChanged() {
        buildHeader()
        styleSend()
        buildTargetSelector()
        buildSourceBadges()
        lastSignature = null
        holders.clear()
        queueContainer.removeAllViews()
        render(latest)
    }

    // ------------------------------------------------------------------ URL, More Options, selector

    private fun showHeaderMenu() {
        com.vails.core.ui.VailsDialog.Builder(activity)
            .setTitle("Downloader")
            .setItems(arrayOf<CharSequence>("Status FFmpeg", "Menu tampilan")) { _, i ->
                if (i == 0) com.vails.core.ui.EngineSheet.show(activity) else showViewMenu()
            }
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun showViewMenu() {
        val prefs = activity.getSharedPreferences("vails_ui", android.content.Context.MODE_PRIVATE)
        com.vails.core.ui.VailsDialog.Builder(activity)
            .setTitle("Tampilan antrean")
            .setSingleChoiceItems(
                arrayOf<CharSequence>("Simple: nama dan status", "Express: pratinjau dan detail"),
                if (prefs.getBoolean("express", true)) 1 else 0,
            ) { d, i ->
                prefs.edit().putBoolean("express", i == 1).apply()
                d.dismiss()
                refresh()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun updateUrlAction() {
        val empty = etUrl.text.isEmpty()
        val icon = if (empty) R.drawable.ic_paste else R.drawable.ic_close
        if (btnUrlAction.tag != icon) { // animasi hanya saat ikon benar-benar berganti
            val first = btnUrlAction.tag == null
            btnUrlAction.tag = icon
            btnUrlAction.setImageResource(icon)
            if (!first) {
                btnUrlAction.alpha = 0f
                btnUrlAction.scaleX = 0.7f
                btnUrlAction.scaleY = 0.7f
                btnUrlAction.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(ANIM_MS).start()
            }
        }
        btnUrlAction.contentDescription = activity.getString(if (empty) R.string.cd_paste else R.string.cd_clear)
    }

    private fun setMore(open: Boolean) {
        if (open == moreOpen) return
        moreOpen = open
        root.findViewById<View>(R.id.imgMore).animate().rotation(if (open) 90f else 0f).setDuration(ANIM_MS).start()
        reveal(morePanel, open)
    }

    private fun updateMoreTitle() {
        root.findViewById<TextView>(R.id.tvMore).text = if (swSha.isChecked) "More Options · SHA-256 aktif" else "More Options"
    }

    /** Animasi tinggi buka/tutup; aman bila ditekan lagi saat animasi masih berjalan. */
    private fun reveal(view: View, show: Boolean) {
        (view.getTag(R.id.morePanel) as? ValueAnimator)?.cancel()
        val from = if (view.visibility == View.VISIBLE) view.height else 0
        val to = if (show) {
            val parent = view.parent as View
            val width = parent.width - parent.paddingLeft - parent.paddingRight
            view.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
            view.measuredHeight
        } else 0
        val original = if (view === etSha) Ui.dp(activity, 48) else ViewGroup.LayoutParams.WRAP_CONTENT
        fun height(h: Int) {
            view.layoutParams = view.layoutParams.apply { this.height = h }
        }
        height(from)
        view.visibility = View.VISIBLE
        val anim = ValueAnimator.ofInt(from, to).setDuration(ANIM_MS)
        anim.addUpdateListener { height(it.animatedValue as Int) }
        anim.addListener(object : AnimatorListenerAdapter() {
            private var cancelled = false
            override fun onAnimationCancel(animation: Animator) { cancelled = true }
            override fun onAnimationEnd(animation: Animator) {
                if (cancelled) return
                if (!show) view.visibility = View.GONE
                height(original)
            }
        })
        view.setTag(R.id.morePanel, anim)
        anim.start()
    }

    private fun buildTargetSelector() {
        selTarget.submit(DownloadTarget.values().map { it.label }, target.ordinal)
    }

    private fun toggleSource(index: Int) {
        val now = engine.settingsStore.load()
        engine.settingsStore.save(
            if (index == 0) now.copy(registryAutoSync = !now.registryAutoSync) else now.copy(bridgeEnabled = !now.bridgeEnabled),
        )
        buildSourceBadges()
    }

    private fun chip(label: String, selected: Boolean, onClick: () -> Unit): TextView =
        TextView(activity).apply {
            text = label
            textSize = 13f
            gravity = Gravity.CENTER
            isSelected = selected
            isClickable = true
            isFocusable = true
            tag = "vt:chip" // latar & warna teks dari tema aktif
            val h = Ui.dp(activity, 16)
            val v = Ui.dp(activity, 9)
            setPadding(h, v, h, v)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = Ui.dp(activity, 8) }
            setOnClickListener { onClick() }
            theme.apply(this)
            if (selected) outline(this)
        }

    /** Chip terpilih: bingkai gradien di atas permukaan gelap. */
    private fun outline(chip: TextView) {
        val c = com.vails.core.theme.ThemeManager.current
        val r = Ui.dp(activity, 24).toFloat()
        val inner = android.graphics.drawable.GradientDrawable().apply { setColor(c.colors.surface); cornerRadius = r }
        val edge = Ui.dp(activity, 2)
        chip.background = android.graphics.drawable.LayerDrawable(arrayOf(c.gradient(c.spec.gradients.primary, r), inner))
            .apply { setLayerInset(1, edge, edge, edge, edge) }
        chip.setTextColor(c.colors.onBackground)
        chip.tag = null // agar penerapan tema berikutnya tidak menimpa bingkai
    }

    private fun styleSend() {
        root.findViewById<View>(R.id.btnQueue).background = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
            intArrayOf(theme.colors.primary, theme.colors.accent),
        ).apply { cornerRadius = Ui.dp(activity, 26).toFloat() }
    }

    // ------------------------------------------------------------------ badge sumber

    private fun buildSourceBadges() {
        val s = engine.settingsStore.load()
        chipsSource.removeAllViews()
        selSource.submit(
            listOf("Raw Registry: " + onOff(s.registryAutoSync), "Manual Bridge: " + onOff(s.bridgeEnabled)),
            sourceIndex,
        )
        addViewChips()
        chipsSource.addView(chip("Antrean & jadwal", false) { showSchedule() })
    }

    private fun showSchedule() {
        val net = engine.netPrefs
        val sheet = VailsSheet(activity, "Antrean & jadwal")
        fun option(label: String, change: () -> Unit) {
            sheet.button(label) {
                change()
                scheduler.networkChanged()
                showSchedule()
            }
        }
        fun bulk(label: String, match: (DownloadStatus) -> Boolean, run: (String) -> Unit) {
            val ids = latest.filter { match(it.status) }.map { it.id }
            if (ids.isNotEmpty()) sheet.button("$label (${ids.size})") {
                ids.forEach(run)
                VailsToast.show(activity, "$label: ${ids.size} item", Severity.SUCCESS)
            }
        }
        bulk("Jeda semua", { it == DownloadStatus.QUEUED || it == DownloadStatus.RESOLVING || it == DownloadStatus.RUNNING }) { scheduler.pause(it) }
        bulk("Lanjutkan semua", { it == DownloadStatus.PAUSED }) { scheduler.resume(it) }
        bulk("Ulangi yang gagal", { it == DownloadStatus.FAILED }) { scheduler.resume(it) }
        option("Wi-Fi saja: " + onOff(net.wifiOnly)) { net.wifiOnly = !net.wifiOnly }
        option("Unduhan paralel: ${net.parallel}") { net.parallel = net.parallel % NetPrefs.MAX_PARALLEL + 1 }
        val caps = listOf(0, 512, 1024, 5120)
        option("Batas kecepatan: " + if (net.capKb == 0) "Off" else "${net.capKb} KB/s") {
            net.capKb = caps[(caps.indexOf(net.capKb) + 1) % caps.size]
        }
        option("Folder per platform: " + onOff(queuePrefs.platformFolders)) { queuePrefs.platformFolders = !queuePrefs.platformFolders }
        val rules = engine.startRules
        sheet.button("Jadwal unduh: " + rules.window.ifEmpty { "kapan saja" }) { editWindow() }
        val floors = listOf(0, 200, 500, 1024, 2048)
        option("Sisakan ruang: " + if (rules.minFreeMb == 0) "Off" else "${rules.minFreeMb} MB") {
            rules.minFreeMb = floors[(floors.indexOf(rules.minFreeMb) + 1) % floors.size]
        }
        sheet.button("Template nama: " + queuePrefs.nameTemplate) { editTemplate() }
        option("Redaksi ekspor: " + onOff(prefs.redactExport)) { prefs.redactExport = !prefs.redactExport }
        if (latest.isNotEmpty()) sheet.button("Pilih banyak…") { showBatch() }
        sheet.button("Cari duplikat") { fileTools.duplicates() }
        sheet.button("Sampah (${Library.trash.all().size})") { showTrash() }
        sheet.text("Wi-Fi dan batas kecepatan tidak berlaku untuk Termux Bridge maupun DownloadManager manual.", 12f)
        sheet.show()
    }

    /** Mengubah metadata di Pustaka; nama berkas diubah lewat "Ganti nama". */
    private fun editMetadata(assetId: String) = Redaction.guard(activity) {
        val record = Library.index.record(assetId) ?: return@guard
        VailsInputSheet(activity, "Edit metadata")
            .field("Judul", record.asset.title)
            .field("Keterangan", record.asset.caption, 4)
            .field("Penulis", record.creator.orEmpty())
            .field("URL sumber", record.asset.sourceUrl.orEmpty())
            .show { (title, caption, creator, source) ->
                when {
                    title.isEmpty() || title.length > 120 -> "Judul harus 1–120 karakter"
                    source.isNotEmpty() && !source.startsWith("https://", true) -> "URL sumber harus https://"
                    else -> {
                        val changedUrl = source != record.asset.sourceUrl.orEmpty()
                        Library.index.put(
                            record.copy(
                                asset = record.asset.copy(title = title, caption = caption, sourceUrl = source.ifEmpty { null }),
                                creator = creator.ifEmpty { null },
                                urlKey = if (changedUrl) null else record.urlKey,
                            ),
                        )
                        VailsToast.show(activity, "Metadata disimpan", Severity.SUCCESS)
                        null
                    }
                }
            }
    }

    private fun renameAsset(assetId: String) = Redaction.guard(activity) {
        val uri = Library.index.resolve(assetId)?.uri ?: return@guard
        val name = AssetFiles.currentName(activity, uri)
        if (name == null) {
            toast("Berkas tidak ditemukan")
            return@guard
        }
        val ext = name.substringAfterLast('.', "")
        VailsInputSheet(activity, if (ext.isEmpty()) "Ganti nama" else "Ganti nama (.$ext)")
            .field("Nama baru", name.substringBeforeLast('.'))
            .show { (base) ->
                AssetFiles.rename(activity, store, assetId, base).also {
                    if (it == null) {
                        VailsToast.show(activity, "Nama diganti", Severity.SUCCESS)
                        refresh()
                    }
                }
            }
    }

    private fun moveToTrash(assetId: String) {
        Library.trash.add(assetId)
        render(latest)
        VailsToast.undo(activity, "Dipindahkan ke Sampah", commit = {}) {
            Library.trash.restore(assetId)
            render(latest)
        }
    }

    private fun copyLinks(urls: List<String>) {
        Redaction.guard(activity) { writeLinks(urls) }
    }

    private fun writeLinks(urls: List<String>) {
        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Vails", urls.joinToString("\n")))
        toast("${urls.size} tautan disalin")
    }

    private fun copyCaptions(list: List<DownloadEntry>) {
        val lines = list.mapNotNull { e ->
            val t = listOfNotNull(e.title, e.caption).filter { it.isNotBlank() }.joinToString(" — ")
            t.takeIf { it.isNotBlank() }?.let { Redaction.mask(activity, it).toString() }
        }
        if (lines.isEmpty()) { toast("Item terpilih tidak punya judul/keterangan"); return }
        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Vails", lines.joinToString("\n")))
        toast("${lines.size} keterangan disalin")
    }

    /** Satu bundle .zip per aset (media + note.md + meta.json), dibagikan sekaligus. Hanya aset yang tercatat di Pustaka. */
    private fun exportBundles(assetIds: List<String>) {
        val redact = prefs.redactExport
        toast("Menyiapkan ${assetIds.size} bundle…")
        Thread {
            val uris = ArrayList<android.net.Uri>()
            var skipped = 0
            for (id in assetIds) {
                try {
                    val asset = Library.index.resolve(id)
                    if (asset == null) { skipped++; continue }
                    val res = ExportBundle.build(
                        context = activity, asset = asset, notes = Library.notes.forAsset(id),
                        record = Library.index.record(id), redact = if (redact) RedactionOptions() else null,
                    )
                    uris += VailsFiles.uriFor(activity, res.file)
                } catch (e: Exception) {
                    skipped++
                }
            }
            main.post {
                if (uris.isEmpty()) {
                    toast("Tidak ada bundle yang bisa dibuat (item belum ada di Pustaka)")
                } else {
                    val send = Intent(Intent.ACTION_SEND_MULTIPLE)
                        .setType("application/zip")
                        .putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    if (skipped > 0) toast("${uris.size} bundle siap, $skipped dilewati")
                    activity.startActivity(Intent.createChooser(send, "Export bundle"))
                }
            }
        }.start()
    }

    private fun showBatch() {
        val entries = latest.filterNot { Library.trash.contains("dl-" + it.id) }
            .sortedByDescending { it.createdAt }.take(MAX_SHOWN)
        val sheet = VailsSheet(activity, "Pilih item")
        val boxes = entries.map { e ->
            CheckBox(activity).apply {
                text = Redaction.name(activity, e.outputName ?: e.fileName) + " · " + e.status.label
                setTextColor(theme.colors.onBackground)
                minHeight = Ui.dp(activity, 48)
                sheet.add(this)
            }
        }
        fun action(label: String, run: (List<DownloadEntry>) -> Unit) {
            sheet.button(label, close = false) {
                val chosen = entries.filterIndexed { i, _ -> boxes[i].isChecked }
                if (chosen.isEmpty()) {
                    toast("Belum ada item dipilih")
                } else {
                    sheet.dismiss()
                    run(chosen)
                }
            }
        }
        sheet.button("Pilih semua", close = false) { boxes.forEach { it.isChecked = true } }
        action("Salin tautan") { list -> copyLinks(list.map { it.url }) }
        action("Salin keterangan (disensor bila Redaksi aktif)") { list -> copyCaptions(list) }
        action("Ekspor bundle (.zip, banyak)") { list -> exportBundles(list.map { "dl-" + it.id }) }
        action("Jeda") { list ->
            list.filter { it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.RESOLVING || it.status == DownloadStatus.RUNNING }
                .forEach { scheduler.pause(it.id) }
        }
        action("Lanjutkan / ulangi") { list ->
            list.filter { it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED }.forEach { scheduler.resume(it.id) }
        }
        action("Pindahkan ke Sampah") { list ->
            val ids = list.map { "dl-" + it.id }.filter { Library.index.record(it) != null }
            if (ids.isEmpty()) {
                toast("Hanya unduhan selesai di pustaka yang bisa dipindahkan")
            } else {
                ids.forEach { Library.trash.add(it) }
                render(latest)
                VailsToast.undo(activity, "${ids.size} item ke Sampah", commit = {}) {
                    ids.forEach { Library.trash.restore(it) }
                    render(latest)
                }
            }
        }
        sheet.show()
    }

    private fun showTrash() {
        val sheet = VailsSheet(activity, "Sampah")
        val ids = Library.trash.all()
        if (ids.isEmpty()) sheet.text("Kosong.")
        ids.forEach { id ->
            val title = Library.index.resolve(id)?.title ?: id
            sheet.button(Redaction.name(activity, title)) { showTrashItem(id) }
        }
        sheet.show()
    }

    private fun showTrashItem(id: String) {
        val asset = Library.index.resolve(id)
        VailsSheet(activity, Redaction.name(activity, asset?.title ?: id)).apply {
            button("Pulihkan") {
                Library.trash.restore(id)
                render(latest)
            }
            button("Hapus permanen…") {
                VailsSheet(activity, "Hapus permanen?").apply {
                    text("Berkas media dihapus dan tidak bisa diurungkan. Catatan tetap disimpan.")
                    button("Ya, hapus berkas") { deleteForever(id) }
                    button("Batal") {}
                }.show()
            }
        }.show()
    }

    private fun deleteForever(id: String) {
        val uri = Library.index.resolve(id)?.uri
        if (uri != null && !AssetFiles.delete(activity, uri)) {
            VailsToast.show(activity, "Berkas gagal dihapus", Severity.DANGER)
            return
        }
        Library.index.remove(id)
        Library.trash.restore(id)
        if (id.startsWith("dl-")) scheduler.remove(id.removePrefix("dl-"))
        render(latest)
    }

    private fun exportBundle(assetId: String) {
        val redact = prefs.redactExport
        toast("Menyiapkan bundle…")
        Thread {
            try {
                val asset = Library.index.resolve(assetId) ?: error("Aset tidak ditemukan")
                val res = ExportBundle.build(
                    context = activity,
                    asset = asset,
                    notes = Library.notes.forAsset(assetId),
                    record = Library.index.record(assetId),
                    redact = if (redact) RedactionOptions() else null,
                )
                val send = Intent(Intent.ACTION_SEND)
                    .setType("application/zip")
                    .putExtra(Intent.EXTRA_STREAM, VailsFiles.uriFor(activity, res.file))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                main.post {
                    if (!res.mediaIncluded) toast("Bundle dibuat tanpa berkas media")
                    activity.startActivity(Intent.createChooser(send, "Export bundle"))
                }
            } catch (e: Exception) {
                main.post { toast("Export gagal: ${e.message}") }
            }
        }.start()
    }

    /** Cari, filter, format, kualitas, dan tampilan digabung dalam satu menu. */
    private fun addViewChips() {
        val changed = query.isNotEmpty() || filter != QueueFilter.ALL
        val label = "Menu antrean" + if (filter != QueueFilter.ALL) " · " + filter.label else ""
        chipsSource.addView(chip(label, changed) { showQueueMenu() })
    }

    private fun showQueueMenu() {
        val s = engine.settingsStore.load()
        val items = mutableListOf<Pair<String, () -> Unit>>()
        items += (if (query.isEmpty()) "Cari" else "Cari: aktif") to { showSearch() }
        items += ("Filter: " + filter.label) to {
            filter = QueueFilter.values()[(filter.ordinal + 1) % QueueFilter.values().size]
            buildSourceBadges()
            render(latest)
        }
        items += (if (s.audioOnly) "Format: Audio" else "Format: Video") to {
            engine.settingsStore.save(engine.settingsStore.load().copy(audioOnly = !s.audioOnly))
            buildSourceBadges()
        }
        if (!s.audioOnly) items += ("Kualitas: " + s.videoQuality) to {
            val now = engine.settingsStore.load()
            val q = com.vails.core.downloader.provider.ProviderSettings.QUALITIES
            engine.settingsStore.save(now.copy(videoQuality = q[(q.indexOf(now.videoQuality) + 1) % q.size]))
            buildSourceBadges()
        }
        items += (if (prefs.cardMode) "Tampilan: Kartu" else "Tampilan: Tabel") to {
            prefs.cardMode = !prefs.cardMode
            buildSourceBadges()
            lastSignature = null
            render(latest)
        }
        items += "Pratinjau: Simple / Express" to { showViewMenu() }
        com.vails.core.ui.VailsDialog.Builder(activity)
            .setTitle("Menu antrean")
            .setItems(items.map { it.first as CharSequence }.toTypedArray()) { _, i -> items[i].second() }
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun matches(e: DownloadEntry): Boolean {
        val statusOk = when (filter) {
            QueueFilter.ALL -> true
            QueueFilter.ACTIVE -> !e.status.isTerminal
            QueueFilter.DONE -> e.status == DownloadStatus.DONE
            QueueFilter.FAILED -> e.status == DownloadStatus.FAILED
        }
        return statusOk && (query.isEmpty() ||
            listOfNotNull(e.outputName, e.fileName, e.title, e.url).any { it.contains(query, ignoreCase = true) })
    }

    private fun editWindow() {
        VailsInputSheet(activity, "Jadwal unduh")
            .field("Jam mulai-selesai, mis. 22-6 (kosong = kapan saja)", engine.startRules.window)
            .show { (value) ->
                if (value.isNotEmpty() && StartRules.parseWindow(value) == null) {
                    "Format: jam-jam, 0 sampai 23, dan tidak boleh sama"
                } else {
                    engine.startRules.window = value
                    com.vails.core.downloader.StartJobService.schedule(activity, value)
                    scheduler.wake()
                    render(latest)
                    null
                }
            }
    }

    private fun editTemplate() {
        VailsInputSheet(activity, "Template nama berkas")
            .field("Token: {name} {platform} {date}", queuePrefs.nameTemplate)
            .show { (value) ->
                when {
                    value.isEmpty() -> {
                        queuePrefs.nameTemplate = NameTemplate.DEFAULT
                        null
                    }
                    "{name}" !in value -> "Harus memuat {name}"
                    else -> {
                        queuePrefs.nameTemplate = value
                        null
                    }
                }
            }
    }

    private fun showSearch() {
        VailsInputSheet(activity, "Cari di antrean")
            .field("Nama, judul, atau tautan (kosongkan untuk reset)", query)
            .show("Cari") { (value) ->
                query = value
                buildSourceBadges()
                render(latest)
                null
            }
    }

    private fun onOff(on: Boolean) = if (on) "ON" else "OFF"

    // ------------------------------------------------------------------ queue

    private fun onQueueBatch(urls: List<String>) {
        if (swSha.isChecked) {
            toast("SHA-256 hanya untuk satu tautan. Matikan dulu untuk batch")
            return
        }
        var added = 0
        var duplicate = 0
        var rejected = 0
        val left = ArrayList<String>()
        urls.forEachIndexed { i, url ->
            val known = try {
                Library.index.findDuplicates(url).any { it.strong }
            } catch (e: Exception) {
                false
            }
            when {
                i >= BatchUrls.MAX -> left += url
                known -> duplicate++
                else -> when (scheduler.enqueue(DownloadDraft(url, null, target))) {
                    is AddResult.Added -> added++
                    is AddResult.Duplicate -> duplicate++
                    is AddResult.Invalid -> { rejected++; left += url }
                    AddResult.Full -> left += url
                }
            }
        }
        etUrl.setText(left.joinToString("\n"))
        hideKeyboard()
        toast("$added masuk antrean, $duplicate duplikat, $rejected ditolak, ${left.size} tersisa di kolom")
    }

    private fun onQueue() {
        val many = BatchUrls.parse(etUrl.text.toString())
        if (many.size > 1) {
            onQueueBatch(many)
            return
        }
        val sha = etSha.text.toString().trim()
        if (swSha.isChecked && sha.isEmpty()) {
            toast("Isi SHA-256 atau matikan toggle verifikasi")
            setMore(true)
            return
        }
        val draft = DownloadDraft(etUrl.text.toString(), if (swSha.isChecked) sha else null, target)
        // 1.1.8: dedup URL ternormalisasi sebelum antre. Hanya kecocokan kuat yang ditawarkan.
        val dup = try {
            Library.index.findDuplicates(draft.url).firstOrNull { it.strong }
        } catch (e: Exception) {
            null
        }
        if (dup != null) {
            showDuplicateDialog(dup, draft)
            return
        }
        doEnqueue(draft)
    }

    /** Duplikat kuat (SHA-256/URL) dari aset lain setelah unduhan selesai; null bila tidak ada. */
    private fun postDownloadDuplicate(e: DownloadEntry): DuplicateMatch? = try {
        val self = Library.index.record("dl-" + e.id)?.asset
        if (self == null) null else Library.index.findDuplicates(e.url, self.sha256, self.sizeBytes, excludeId = self.id).firstOrNull { it.strong }
    } catch (ex: Exception) {
        null
    }

    private fun showPostDuplicateDialog(e: DownloadEntry, dup: DuplicateMatch) {
        val old = dup.record.asset
        val newId = "dl-" + e.id
        VailsSheet(activity, "Berkas ini sudah ada").apply {
            text("Sama dengan \"${old.title}\". Pakai berkas lama dan pindahkan catatan ke sana? Berkas baru tidak dihapus.")
            button("Pakai yang lama") {
                Thread {
                    Library.notes.reassign(newId, old.id, System.currentTimeMillis())
                    Library.index.remove(newId)
                    Library.refreshNoteCount(old.id)
                    main.post { report(router.openAsset(old.id)) }
                }.start()
            }
            button("Simpan keduanya") { if (prefs.autoOpen && e.outputUri != null) report(dispatcher.open(e)) }
        }.show()
    }

    private fun showDuplicateDialog(dup: DuplicateMatch, draft: DownloadDraft) {
        val a = dup.record.asset
        val why = if (DuplicateReason.SAME_URL in dup.reasons) "URL yang sama" else "SHA-256 yang sama"
        VailsSheet(activity, "Sudah pernah diunduh").apply {
            text("${a.title} (${a.kind.label}) cocok dengan $why.")
            button("Buka yang lama") { report(router.openAsset(a.id)) }
            button("Catatan ke berkas lama") { activity.startActivity(NotesScreen.intentFor(activity, assetId = a.id)) }
            button("Unduh lagi") { doEnqueue(draft) }
        }.show()
    }

    private fun showPicker(e: DownloadEntry) {
        val urls = engine.pickerOffers.get(e.id)
        if (urls.isEmpty()) return
        val sheet = VailsSheet(activity, "${urls.size} item lain dari postingan")
        val boxes = urls.mapIndexed { i, url ->
            CheckBox(activity).apply {
                val ext = UrlRules.extensionOf(url).ifEmpty { "media" }
                text = "Item ${i + 2} · $ext"
                setTextColor(theme.colors.onBackground)
                minHeight = Ui.dp(activity, 48)
                sheet.add(this)
            }
        }
        sheet.button("Pilih semua", close = false) { boxes.forEach { it.isChecked = true } }
        sheet.button("Unduh yang dipilih", close = false) {
            val chosen = urls.filterIndexed { i, _ -> boxes[i].isChecked }
            if (chosen.isEmpty()) {
                toast("Belum ada item dipilih")
            } else {
                // Yang gagal masuk antrean (mis. penuh) tetap ditawarkan.
                val left = urls.filter { url ->
                    url !in chosen || scheduler.enqueue(DownloadDraft(url, null, DownloadTarget.MEDIA)).let {
                        it !is AddResult.Added && it !is AddResult.Duplicate
                    }
                }
                if (left.isEmpty()) engine.pickerOffers.clear(e.id) else engine.pickerOffers.put(e.id, left)
                toast("${urls.size - left.size} item masuk antrean")
                render(latest)
                sheet.dismiss()
            }
        }
        sheet.button("Buang tawaran ini") {
            engine.pickerOffers.clear(e.id)
            render(latest)
        }
        sheet.show()
    }

    private fun doEnqueue(draft: DownloadDraft) {
        when (val r = scheduler.enqueue(draft)) {
            is AddResult.Added -> {
                etUrl.text.clear()
                etSha.text.clear()
                hideKeyboard()
                toast("Ditambahkan: ${r.entry.fileName}")
            }
            is AddResult.Duplicate -> toast("URL ini sudah ada di antrean")
            is AddResult.Invalid -> toast(r.reason)
            AddResult.Full -> toast("Antrean penuh (bersihkan item selesai)")
        }
    }

    private fun onFinished(e: DownloadEntry) {
        when (e.status) {
            DownloadStatus.DONE -> {
                toast(e.error ?: "Selesai: ${e.outputName ?: e.fileName}")
                val dup = postDownloadDuplicate(e)
                if (dup != null) showPostDuplicateDialog(e, dup)
                else if (prefs.autoOpen && e.outputUri != null) report(dispatcher.open(e))
            }
            DownloadStatus.FAILED -> toast("Gagal: ${e.fileName} — ketuk item untuk Lihat log / DownloadManager / browser / aplikasi lain")
            else -> Unit
        }
    }

    // ------------------------------------------------------------------ render

    private fun scheduleRender() {
        if (pendingRender) return
        pendingRender = true
        main.postDelayed(renderRunnable, RENDER_INTERVAL_MS)
    }

    private fun render(entries: List<DownloadEntry>) {
        val all = entries.filterNot { Library.trash.contains("dl-" + it.id) }.sortedByDescending { it.createdAt }
        val summary = DownloadSummary.of(all)
        header?.setExtra("${all.size} unduhan")

        tvEmpty.visibility = if (all.isEmpty()) View.VISIBLE else View.GONE
        queueTable.visibility = if (all.isEmpty()) View.GONE else View.VISIBLE
        tvClear.visibility = if (all.any { it.status.isTerminal }) View.VISIBLE else View.GONE
        tvCount.text = when {
            all.isEmpty() -> ""
            all.size > MAX_SHOWN -> "$MAX_SHOWN terbaru dari ${all.size}"
            else -> "${all.size} item"
        }
        tvState.setTextColor(colorFor(summary.state))
        tvState.text = "● ${summary.state.label} · ${summary.describe()}" +
            (if (all.any { it.status == DownloadStatus.QUEUED }) engine.startRules.blockReason()?.let { " · $it" }.orEmpty() else "")   // IconTextView

        val visible = all.filter { matches(it) }.sortedByDescending { queuePrefs.isPinned(it.id) }
        if (query.isNotEmpty() || filter != QueueFilter.ALL) tvCount.text = "${visible.size} dari ${all.size} cocok"
        val shown = visible.take(MAX_SHOWN)
        val signature = shown.joinToString("|") { it.id }
        if (signature != lastSignature) {
            lastSignature = signature
            val cards = prefs.cardMode
            root.findViewById<View>(R.id.queueTableHeader).visibility = if (cards) View.GONE else View.VISIBLE
            queueTable.background = if (cards) null else theme.tableContainer()
            val ids = shown.map { it.id }.toSet()
            val existing = all.map { it.id }.toSet()
            holders.keys.filter { it !in ids }.forEach { id ->
                holders.remove(id)?.let {
                    // Animasi hanya untuk item yang benar-benar terhapus, bukan yang tersaring.
                    if (id in existing) queueContainer.removeView(it.view) else collapseRow(it)
                }
            }
            var fresh = 0
            shown.forEachIndexed { i, e ->
                val h = holders[e.id] ?: RowHolder(inflater.inflate(R.layout.item_queue, queueContainer, false)).also {
                    theme.apply(it.view)
                    it.view.clipToOutline = true
                    holders[e.id] = it
                    it.view.alpha = 0f // hanya item baru yang memudar masuk
                    it.view.translationY = Ui.dp(activity, 8).toFloat()
                    it.view.animate().alpha(1f).translationY(0f).setStartDelay(35L * minOf(fresh++, 6)).setDuration(180).start()
                }
                // Lewati baris yang sedang menutup agar posisinya tidak loncat.
                var at = 0
                var live = 0
                while (at < queueContainer.childCount) {
                    if (queueContainer.getChildAt(at) !in leaving) {
                        if (live == i) break
                        live++
                    }
                    at++
                }
                if (queueContainer.getChildAt(at) !== h.view) {
                    (h.view.parent as? ViewGroup)?.removeView(h.view)
                    queueContainer.addView(h.view, at.coerceAtMost(queueContainer.childCount))
                }
                (h.view.layoutParams as LinearLayout.LayoutParams).bottomMargin = Ui.dp(activity, if (cards) 12 else 4)
            }
        }
        shown.forEach { e -> holders[e.id]?.let { bind(it, e) } }
        infoView?.let { (id, view) ->
            all.firstOrNull { it.id == id }?.takeIf { view.isAttachedToWindow }?.let { view.text = infoText(it) }
        }
        onQueueChanged(all)
    }

    private fun animateStatus(h: RowHolder, done: Boolean) {
        h.meta.animate().cancel()
        h.meta.alpha = 0.25f
        h.meta.animate().alpha(1f).setDuration(ANIM_MS).start()
        h.dot.animate().cancel()
        val from = if (done) 1.7f else 1.25f // selesai: denyut sedikit lebih besar
        h.dot.scaleX = from
        h.dot.scaleY = from
        h.dot.animate().scaleX(1f).scaleY(1f).setDuration(if (done) 320L else ANIM_MS).start()
    }

    /** Memudar lalu menutup tinggi; skala animator 0 membuatnya langsung selesai. */
    private fun collapseRow(h: RowHolder) {
        val view = h.view
        leaving.add(view)
        view.animate().cancel()
        h.action.setOnClickListener(null)
        h.action.isEnabled = false
        view.setOnClickListener(null)
        view.setOnLongClickListener(null)
        view.isEnabled = false
        val from = view.height
        ValueAnimator.ofFloat(1f, 0f).setDuration(ANIM_MS).apply {
            addUpdateListener {
                val f = it.animatedValue as Float
                view.alpha = f
                view.layoutParams = view.layoutParams.apply { height = (from * f).toInt() }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    leaving.remove(view)
                    queueContainer.removeView(view)
                }
            })
            start()
        }
    }

    private fun bind(h: RowHolder, e: DownloadEntry) {
        val host = try { URI(e.url).host.orEmpty() } catch (ex: Exception) { "" }
        h.name.text = e.outputName ?: e.fileName
        h.dot.imageTintList = ColorStateList.valueOf(colorFor(e.status))
        val previous = h.status
        h.status = e.status
        // Hanya perubahan status nyata yang dianimasikan, bukan ikatan pertama.
        if (previous != null && previous != e.status) animateStatus(h, e.status == DownloadStatus.DONE)

        h.wave.setActive(
            e.status == DownloadStatus.RESOLVING || e.status == DownloadStatus.RUNNING || e.status == DownloadStatus.VERIFYING,
        )

        val label = actionLabel(e)
        h.action.visibility = if (label == null) View.GONE else View.VISIBLE
        h.action.text = label
        h.action.setOnClickListener { primaryAction(e) }
        h.note.visibility = if (e.status != DownloadStatus.DONE && e.status != DownloadStatus.CANCELED) View.VISIBLE else View.GONE
        h.note.setOnClickListener { activity.startActivity(NotesScreen.intentFor(activity, sourceUrl = e.url)) }
        val offers = engine.pickerOffers.get(e.id).size
        if (offers > 0) {
            h.action.visibility = View.VISIBLE
            h.action.text = "Pilih $offers"
            h.action.setOnClickListener { showPicker(e) }
        }
        val express = activity.getSharedPreferences("vails_ui", android.content.Context.MODE_PRIVATE).getBoolean("express", true)
        val source = e.outputUri?.takeIf { express && e.status == DownloadStatus.DONE }
        val size = e.bytesTotal.takeIf { it > 0 && e.strategy != "termux-bridge-job" }?.let { DownloadFormat.bytes(it) }
        h.state.text = e.status.label
        h.meta.text = if (!express) "" else listOfNotNull(
            "Pin".takeIf { queuePrefs.isPinned(e.id) },
            providerLabel(e.provider),
            host.ifEmpty { null },
            e.target.takeIf { it != DownloadTarget.AUTO }?.label,
        ).joinToString(" • ")
        h.info.setColorFilter(if (e.status == DownloadStatus.FAILED) theme.colors.bad else 0xFF4EE6D8.toInt())
        h.info.setOnClickListener { showInfo(e) }
        if (source != null) {
            Preview.bind(activity, h.thumb, h.thumbText, source)
        } else {
            h.thumb.tag = null
            h.thumb.setImageDrawable(null)
            h.thumbText.text = if (express) size.orEmpty() else ""
        }
        h.more.setOnClickListener { showActions(e) }
        // Ketuk membuka Viewer bila sudah selesai; tahan menampilkan menu.
        h.view.setOnClickListener { if (source != null) primaryAction(e) else showActions(e) }
        h.view.setOnLongClickListener {
            val kind = DownloadMime.forName(e.outputName ?: e.fileName).orEmpty().substringBefore('/')
            if (e.status == DownloadStatus.DONE && e.outputUri != null && kind in setOf("image", "video", "audio")) openImmersive(h.view, e)
            else showActions(e)
            true
        }
    }

    private fun providerLabel(id: String?): String? = when (id) {
        "direct-http" -> "HTTP"
        "api-chain" -> "API chain"
        "configurable-api" -> "API"
        "termux-bridge" -> "Termux"
        "backup-endpoints" -> "API cadangan"
        "github-release" -> "GitHub"
        "pinterest" -> "Pinterest"
        else -> null
    }

    private fun openImmersive(card: View, e: DownloadEntry) = ImmersiveViewer(
        activity, e,
        providerLabel(e.provider) ?: runCatching { URI(e.url).host }.getOrNull() ?: "Vails",
        actions = viewerActions(e),
    ).let { viewer ->
        closeViewer = viewer::dismiss
        viewer.show(card)
    }

    private var closeViewer: (() -> Unit)? = null

    private fun viewerActions(e: DownloadEntry): List<Action> {
        val uri = android.net.Uri.parse(e.outputUri)
        val assetId = "dl-" + e.id
        return listOf(
            Action(R.drawable.ic_line_share, "Bagikan") { report(dispatcher.share(e)) },
            Action(R.drawable.ic_line_open, "Buka dengan aplikasi lain", true) { openExternal(e, uri) },
            Action(R.drawable.ic_line_edit, "Edit media", true) { report(router.openEditor(null, uri)) },
            Action(R.drawable.ic_line_convert, "Konversi", true) {
                report(router.route(ModuleId.CONVERTER, ModulePayload(ModuleActions.CONVERT, listOf(uri))))
            },
            Action(R.drawable.ic_line_album, "Sematkan di Album") {
                if (Library.index.resolve(assetId) == null) toast("Berkas belum ada di Pustaka")
                else {
                    com.vails.core.album.AlbumRepository.setPinned(activity, listOf(assetId), true)
                    toast("Disematkan di Album")
                }
            },
            Action(R.drawable.ic_line_link, "Salin sumber") { copyLinks(listOf(e.url)) },
            Action(R.drawable.ic_line_trash, "Hapus dari antrean") {
                VailsSheet(activity, "Hapus dari antrean?").apply {
                    button("Hapus") { closeViewer?.invoke(); scheduler.remove(e.id) }
                    button("Batal") {}
                }.show()
            },
        )
    }

    private fun openExternal(e: DownloadEntry, uri: android.net.Uri) {
        val view = android.content.Intent(android.content.Intent.ACTION_VIEW)
            .setDataAndType(uri, DownloadMime.forName(e.outputName ?: e.fileName) ?: "*/*")
            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { activity.startActivity(android.content.Intent.createChooser(view, "Buka dengan")) }
            .onFailure { toast("Tidak ada aplikasi yang bisa membuka berkas ini") }
    }

    private var infoView: Pair<String, TextView>? = null

    private fun showInfo(e: DownloadEntry) {
        val sheet = VailsSheet(activity, "Detail proses")
        infoView = e.id to sheet.text(infoText(e))
        if (!e.log.isNullOrEmpty() || e.error != null) sheet.button("Diagnostik") { showLog(e) }
        sheet.show()
    }

    private fun infoText(e: DownloadEntry): String {
        val reached = when (e.status) {
            DownloadStatus.QUEUED -> -1
            DownloadStatus.RESOLVING -> 0
            DownloadStatus.RUNNING -> 1
            DownloadStatus.VERIFYING -> 2
            DownloadStatus.DONE -> 4
            else -> if (e.bytesDone > 0) 1 else 0
        }
        val stages = listOf("Memproses tautan", "Mengunduh", "Verifikasi", "Selesai").mapIndexed { i, name ->
            val state = when {
                i < reached -> "selesai"
                i > reached -> "menunggu"
                e.status == DownloadStatus.FAILED -> "gagal"
                e.status == DownloadStatus.PAUSED -> "dijeda"
                e.status == DownloadStatus.CANCELED -> "dibatalkan"
                else -> "berjalan"
            }
            "$name: $state"
        }.joinToString("\n")
        val percent = if (e.status == DownloadStatus.DONE) 100 else e.progressPercent
        val text = buildString {
            append(e.outputName ?: e.fileName).append("\n\n").append(stages)
            append("\n\nStatus: ").append(e.status.label)
            append("\nPersentase: ").append(if (percent >= 0) "$percent%" else "belum diketahui")
            if (e.bytesDone > 0 && e.strategy != "termux-bridge-job") append("\nTerunduh: ").append(DownloadFormat.bytes(e.bytesDone))
            append("\nProvider/API: ").append(providerLabel(e.provider) ?: e.provider ?: "belum dipilih")
            append("\nSumber: ").append(runCatching { URI(e.url).host }.getOrNull() ?: "-")
            if (e.sha256 != null) append("\nSHA-256: ").append(if (e.status == DownloadStatus.DONE) "cocok" else "belum diperiksa")
            e.log?.let { append("\n\nJejak:\n").append(ChainTrace.format(it)) }
            e.error?.let { append(if (e.status == DownloadStatus.FAILED) "\n\nError: " else "\n\nCatatan: ").append(it) }
        }
        return com.vails.core.ui.Redaction.mask(activity, LogSanitizer.sanitize(text)).toString()
    }

    private fun actionLabel(e: DownloadEntry): String? = when (e.status) {
        DownloadStatus.DONE -> null
        DownloadStatus.RUNNING, DownloadStatus.RESOLVING, DownloadStatus.QUEUED -> "Jeda"
        DownloadStatus.PAUSED -> "Lanjut"
        DownloadStatus.FAILED, DownloadStatus.CANCELED -> "Ulangi"
        DownloadStatus.VERIFYING -> null
    }

    private fun primaryAction(e: DownloadEntry) {
        when (e.status) {
            DownloadStatus.DONE -> report(dispatcher.open(e))
            DownloadStatus.RUNNING, DownloadStatus.RESOLVING, DownloadStatus.QUEUED -> scheduler.pause(e.id)
            DownloadStatus.PAUSED, DownloadStatus.FAILED, DownloadStatus.CANCELED -> scheduler.resume(e.id)
            DownloadStatus.VERIFYING -> Unit
        }
    }

    private fun showActions(e: DownloadEntry) {
        val labels = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()
        fun add(label: String, action: () -> Unit) {
            labels += label
            actions += action
        }
        when (e.status) {
            DownloadStatus.DONE -> if (e.outputUri != null) {
                add("Buka di Viewer") { report(dispatcher.open(e)) }
                add("Bagikan") { report(dispatcher.share(e)) }
            }
            DownloadStatus.RUNNING, DownloadStatus.RESOLVING, DownloadStatus.QUEUED -> {
                add("Jeda") { scheduler.pause(e.id) }
                add("Batalkan") { scheduler.cancel(e.id) }
            }
            DownloadStatus.PAUSED -> {
                add("Lanjut") { scheduler.resume(e.id) }
                add("Batalkan") { scheduler.cancel(e.id) }
            }
            DownloadStatus.FAILED -> {
                if (!e.error.isNullOrEmpty()) add("Lihat alasan") {
                    VailsSheet(activity, "Alasan gagal").apply { text(e.error.orEmpty()) }.show()
                }
                add("Ulangi") { scheduler.resume(e.id) }
                if (FallbackLauncher.dmUrl(e) != null) add("Unduh via DownloadManager") {
                    toast(FallbackLauncher.downloadManager(activity, e) ?: "Diantrekan di DownloadManager → folder Download/Vails")
                }
                add("Buka di browser") { if (!FallbackLauncher.openInBrowser(activity, e.url)) toast("Tidak ada browser") }
                add("Kirim ke aplikasi downloader lain") { if (!FallbackLauncher.shareToOtherApp(activity, e.url)) toast("Tidak ada aplikasi yang bisa menerima") }
                add("Batalkan") { scheduler.cancel(e.id) }
            }
            DownloadStatus.CANCELED -> add("Antrekan ulang") { scheduler.resume(e.id) }
            DownloadStatus.VERIFYING -> Unit
        }
        // Draft Queue Link: tulis catatan sejak masih antre; otomatis tertaut saat aset selesai di-commit.
        if (e.status == DownloadStatus.DONE && Library.index.resolve("dl-" + e.id) != null) {
            add("Ganti nama") { renameAsset("dl-" + e.id) }
            add("Edit metadata") { editMetadata("dl-" + e.id) }
            add("Pindahkan ke Sampah") { moveToTrash("dl-" + e.id) }
            add("Export bundle (.zip)") { exportBundle("dl-" + e.id) }
            add("Catatan") { activity.startActivity(NotesScreen.intentFor(activity, assetId = "dl-" + e.id)) }
        } else if (e.status != DownloadStatus.CANCELED) {
            add("Catatan draft") { activity.startActivity(NotesScreen.intentFor(activity, sourceUrl = e.url)) }
        }
        if (!e.log.isNullOrEmpty() || e.error != null) add("Diagnostik") { showLog(e) }
        if (engine.pickerOffers.get(e.id).isNotEmpty()) add("Pilih item lain") { showPicker(e) }
        if (e.status == DownloadStatus.DONE && e.outputUri != null) {
            add("Periksa checksum") { fileTools.checksum(e) }
            if (fileTools.isZip(e)) add("Cek & ekstrak ZIP") { fileTools.inspectZip(e) }
        }
        add(if (queuePrefs.isPinned(e.id)) "Lepas pin" else "Pin & prioritaskan") {
            queuePrefs.togglePin(e.id)
            render(latest)
        }
        add("Salin tautan") { copyLinks(listOf(e.url)) }
        add("Hapus dari daftar") {
            val row = holders[e.id]?.view
            row?.visibility = View.GONE
            VailsToast.undo(activity, "Item dihapus", commit = { scheduler.remove(e.id) }) { row?.visibility = View.VISIBLE }
        }
        val menu = VailsSheet(activity, e.outputName ?: e.fileName)
        labels.forEachIndexed { i, label -> menu.button(label) { actions[i]() } }
        menu.show()
    }

    private fun showLog(e: DownloadEntry) {
        val sha = when {
            e.sha256 == null -> "– SHA-256 tidak diisi"
            e.status == DownloadStatus.DONE -> "✓ SHA-256 cocok"
            e.status == DownloadStatus.VERIFYING -> "… SHA-256"
            else -> "– SHA-256 belum diperiksa"
        }
        val tail = if (e.status == DownloadStatus.DONE) "\n✓ Disimpan" else ""
        val error = e.error?.takeIf { e.status == DownloadStatus.FAILED }?.let { "\n\n$it" }.orEmpty()
        val text = LogSanitizer.sanitize(ChainTrace.format(e.log.orEmpty()) + "\n" + sha + tail + error)
        val sheet = VailsSheet(activity, "Diagnostik")
        sheet.text(text).apply {
            typeface = android.graphics.Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        val host = runCatching { URI(e.url).host }.getOrNull()
        if (host != null) {
            val detail = DiagLog.snapshot().filter { host in it }.takeLast(12).joinToString("\n")
            if (detail.isNotEmpty()) sheet.text(LogSanitizer.sanitize(detail), 12f)
        }
        sheet.button("Salin log", close = false) {
            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Vails log", text))
            toast("Log tersanitasi disalin")
        }
        if (e.status == DownloadStatus.FAILED) {
            if (FallbackLauncher.dmUrl(e) != null) {
                sheet.text("DownloadManager tidak memeriksa SHA-256/ZIP.", 12f)
                sheet.button("Unduh via DownloadManager") {
                    toast(FallbackLauncher.downloadManager(activity, e) ?: "Diantrekan di DownloadManager")
                }
            }
            sheet.button("Buka di browser") { if (!FallbackLauncher.openInBrowser(activity, e.url)) toast("Tidak ada browser") }
            sheet.button("Kirim ke aplikasi lain") { if (!FallbackLauncher.shareToOtherApp(activity, e.url)) toast("Tidak ada aplikasi penerima") }
        }
        sheet.show()
    }

    private fun report(result: ModuleResult) = Ui.report(activity, result)

    private fun colorFor(s: DownloadStatus): Int = when (s) {
        DownloadStatus.QUEUED -> theme.colors.primary
        DownloadStatus.RUNNING, DownloadStatus.RESOLVING, DownloadStatus.VERIFYING -> theme.colors.accent
        DownloadStatus.PAUSED -> theme.colors.warn
        DownloadStatus.DONE -> theme.colors.ok
        DownloadStatus.FAILED -> theme.colors.bad
        DownloadStatus.CANCELED -> theme.colors.muted
    }

    private fun colorFor(s: DownloaderUiState): Int = when (s) {
        DownloaderUiState.IDLE -> theme.colors.muted
        DownloaderUiState.QUEUED -> theme.colors.primary
        DownloaderUiState.RUNNING, DownloaderUiState.VERIFYING -> theme.colors.accent
        DownloaderUiState.PAUSED -> theme.colors.warn
        DownloaderUiState.DONE -> theme.colors.ok
        DownloaderUiState.FAILED -> theme.colors.bad
    }

    private fun hideKeyboard() {
        val imm = activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(etUrl.windowToken, 0)
        etUrl.clearFocus()
        etSha.clearFocus()
    }

    private fun toast(msg: String) = com.vails.core.ui.VailsToast.show(activity, msg)

    private companion object {
        const val MAX_SHOWN = 50
        const val ANIM_MS = 200L
        const val RENDER_INTERVAL_MS = 250L
        val URL_REGEX = Regex("https?://\\S+", RegexOption.IGNORE_CASE)
    }
}
