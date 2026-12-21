package com.vails.core.downloader.ui

import android.app.Activity
import android.app.AlertDialog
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
import android.widget.ProgressBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.vails.contract.LogSanitizer
import com.vails.contract.ModuleResult
import com.vails.contract.ModuleRouter
import com.vails.core.R
import com.vails.core.downloader.BatchUrls
import com.vails.core.downloader.ChainTrace
import com.vails.core.downloader.DownloadDraft
import com.vails.core.downloader.exec.FallbackLauncher
import com.vails.core.downloader.DownloadEngine
import com.vails.core.downloader.DownloadEntry
import com.vails.core.downloader.DownloadStatus
import com.vails.core.downloader.DownloadSummary
import com.vails.core.downloader.UrlRules
import com.vails.core.diag.DiagLog
import com.vails.core.downloader.DownloadTarget
import com.vails.core.downloader.DownloaderUiState
import com.vails.core.downloader.engine.AddResult
import com.vails.core.downloader.engine.QueueStore
import com.vails.core.downloader.engine.DownloadScheduler
import com.vails.core.downloader.exec.OutputDispatcher
import com.vails.core.library.DuplicateMatch
import com.vails.core.library.DuplicateReason
import com.vails.core.library.Library
import com.vails.core.notes.ui.NotesScreen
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
    private val inflater = LayoutInflater.from(activity)
    private val main = Handler(Looper.getMainLooper())

    private val etUrl: EditText = root.findViewById(R.id.etUrl)
    private val etSha: EditText = root.findViewById(R.id.etSha)
    private val swSha: Switch = root.findViewById(R.id.swSha)
    private val swAutoOpen: Switch = root.findViewById(R.id.swAutoOpen)
    private val chipsTarget: LinearLayout = root.findViewById(R.id.chipsTarget)
    private val queueContainer: LinearLayout = root.findViewById(R.id.queueContainer)
    private val tvEmpty: TextView = root.findViewById(R.id.tvQueueEmpty)
    private val tvCount: TextView = root.findViewById(R.id.tvQueueCount)
    private val tvState: TextView = root.findViewById(R.id.tvQueueState)
    private val tvClear: TextView = root.findViewById(R.id.tvClearFinished)
    private val queueTable: View = root.findViewById(R.id.queueTable)

    private val theme get() = ThemeManager.current

    private val chipsSource: LinearLayout = root.findViewById(R.id.chipsSource)
    private var target = DownloadTarget.AUTO
    private var latest: List<DownloadEntry> = emptyList()
    private var lastSignature: String? = null
    private var pendingRender = false
    private var unsubscribeStore: (() -> Unit)? = null
    private var unsubscribeFinish: (() -> Unit)? = null
    private val holders = LinkedHashMap<String, RowHolder>()

    private class RowHolder(val view: View) {
        val name: TextView = view.findViewById(R.id.tvName)
        val meta: TextView = view.findViewById(R.id.tvMeta)
        val detail: TextView = view.findViewById(R.id.tvDetail)
        val dot: ImageView = view.findViewById(R.id.imgStatus)
        val progress: ProgressBar = view.findViewById(R.id.pbItem)
        val action: TextView = view.findViewById(R.id.btnAction)
        val note: TextView = view.findViewById(R.id.btnNote)
    }

    private val renderRunnable = Runnable {
        pendingRender = false
        render(latest)
    }

    init {
        buildTargetChips()
        buildSourceBadges()
        swAutoOpen.isChecked = prefs.autoOpen
        swAutoOpen.setOnCheckedChangeListener { _, on -> prefs.autoOpen = on }
        swSha.setOnCheckedChangeListener { _, on ->
            etSha.visibility = if (on) View.VISIBLE else View.GONE
            if (on) etSha.requestFocus()
        }
        root.findViewById<View>(R.id.btnPaste).setOnClickListener { pasteFromClipboard(focus = false) }
        root.findViewById<View>(R.id.btnClear).setOnClickListener {
            etUrl.text.clear()
            etSha.text.clear()
        }
        root.findViewById<View>(R.id.btnQueue).setOnClickListener { onQueue() }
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
        render(latest)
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
        buildTargetChips()
        buildSourceBadges()
        lastSignature = null
        render(latest)
    }

    // ------------------------------------------------------------------ chip target

    private fun buildTargetChips() {
        chipsTarget.removeAllViews()
        DownloadTarget.values().forEach { t ->
            chipsTarget.addView(chip(t.label, t == target) {
                target = t
                buildTargetChips()
            })
        }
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
        }

    // ------------------------------------------------------------------ badge sumber

    private fun buildSourceBadges() {
        val s = engine.settingsStore.load()
        chipsSource.removeAllViews()
        chipsSource.addView(chip("Raw Registry: " + onOff(s.registryAutoSync), s.registryAutoSync) {
            val now = engine.settingsStore.load()
            engine.settingsStore.save(now.copy(registryAutoSync = !now.registryAutoSync))
            buildSourceBadges()
        })
        chipsSource.addView(chip("Manual Bridge: " + onOff(s.bridgeEnabled), s.bridgeEnabled) {
            val now = engine.settingsStore.load()
            engine.settingsStore.save(now.copy(bridgeEnabled = !now.bridgeEnabled))
            buildSourceBadges()
        })
        addViewChips()
        chipsSource.addView(chip("Jadwal & ekspor", false) { showSchedule() })
    }

    private fun showSchedule() {
        val net = engine.netPrefs
        val sheet = Sheet(activity, "Jadwal & ekspor")
        fun option(label: String, change: () -> Unit) {
            sheet.button(label) {
                change()
                scheduler.networkChanged()
                showSchedule()
            }
        }
        option("Wi-Fi saja: " + onOff(net.wifiOnly)) { net.wifiOnly = !net.wifiOnly }
        option("Unduhan paralel: ${net.parallel}") { net.parallel = net.parallel % NetPrefs.MAX_PARALLEL + 1 }
        val caps = listOf(0, 512, 1024, 5120)
        option("Batas kecepatan: " + if (net.capKb == 0) "Off" else "${net.capKb} KB/s") {
            net.capKb = caps[(caps.indexOf(net.capKb) + 1) % caps.size]
        }
        option("Redaksi ekspor: " + onOff(prefs.redactExport)) { prefs.redactExport = !prefs.redactExport }
        sheet.text("Wi-Fi dan batas kecepatan tidak berlaku untuk Termux Bridge maupun DownloadManager manual.", 12f)
        sheet.show()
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

    private fun addViewChips() {
        val s = engine.settingsStore.load()
        chipsSource.addView(chip(if (s.audioOnly) "Format: Audio" else "Format: Video", s.audioOnly) {
            val now = engine.settingsStore.load()
            engine.settingsStore.save(now.copy(audioOnly = !now.audioOnly))
            buildSourceBadges()
        })
        if (!s.audioOnly) chipsSource.addView(chip("Kualitas: " + s.videoQuality, false) {
            val now = engine.settingsStore.load()
            val q = com.vails.core.downloader.provider.ProviderSettings.QUALITIES
            engine.settingsStore.save(now.copy(videoQuality = q[(q.indexOf(now.videoQuality) + 1) % q.size]))
            buildSourceBadges()
        })
        chipsSource.addView(chip(if (prefs.cardMode) "Tampilan: Kartu" else "Tampilan: Tabel", false) {
            prefs.cardMode = !prefs.cardMode
            buildSourceBadges()
            lastSignature = null
            render(latest)
        })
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
        AlertDialog.Builder(activity)
            .setTitle("Berkas ini sudah ada")
            .setMessage("Unduhan baru sama dengan \"${old.title}\". Pakai berkas lama dan pindahkan catatan baru ke sana? (Berkas baru tidak dihapus dari penyimpanan.)")
            .setPositiveButton("Pakai yang lama") { _, _ ->
                Thread {
                    Library.notes.reassign(newId, old.id, System.currentTimeMillis())
                    Library.index.remove(newId)
                    Library.refreshNoteCount(old.id)
                    main.post { report(router.openAsset(old.id)) }
                }.start()
            }
            .setNegativeButton("Simpan keduanya") { _, _ ->
                if (prefs.autoOpen && e.outputUri != null) report(dispatcher.open(e))
            }
            .show()
    }

    private fun showDuplicateDialog(dup: DuplicateMatch, draft: DownloadDraft) {
        val a = dup.record.asset
        val why = if (DuplicateReason.SAME_URL in dup.reasons) "URL yang sama" else "SHA-256 yang sama"
        Sheet(activity, "Sudah pernah diunduh").apply {
            text("${a.title} (${a.kind.label}) cocok dengan $why.")
            button("Buka yang lama") { report(router.openAsset(a.id)) }
            button("Catatan ke berkas lama") { activity.startActivity(NotesScreen.intentFor(activity, assetId = a.id)) }
            button("Unduh lagi") { doEnqueue(draft) }
        }.show()
    }

    private fun showPicker(e: DownloadEntry) {
        val urls = engine.pickerOffers.get(e.id)
        if (urls.isEmpty()) return
        val sheet = Sheet(activity, "${urls.size} item lain dari postingan")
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
        val all = entries.sortedByDescending { it.createdAt }
        val summary = DownloadSummary.of(all)

        tvEmpty.visibility = if (all.isEmpty()) View.VISIBLE else View.GONE
        queueTable.visibility = if (all.isEmpty()) View.GONE else View.VISIBLE
        tvClear.visibility = if (all.any { it.status.isTerminal }) View.VISIBLE else View.GONE
        tvCount.text = when {
            all.isEmpty() -> ""
            all.size > MAX_SHOWN -> "$MAX_SHOWN terbaru dari ${all.size}"
            else -> "${all.size} item"
        }
        tvState.setTextColor(colorFor(summary.state))
        tvState.text = "● ${summary.state.label} · ${summary.describe()}"   // IconTextView

        val shown = all.take(MAX_SHOWN)
        val signature = shown.joinToString("|") { "${it.id}:${it.status}:${it.outputUri != null}" }
        if (signature != lastSignature) {
            lastSignature = signature
            queueContainer.removeAllViews()
            val cards = prefs.cardMode
            root.findViewById<View>(R.id.queueTableHeader).visibility = if (cards) View.GONE else View.VISIBLE
            queueTable.background = if (cards) null else theme.tableContainer()
            holders.clear()
            shown.forEachIndexed { i, e ->
                val h = RowHolder(inflater.inflate(R.layout.item_queue, queueContainer, false))
                theme.apply(h.view)
                // Zebra + sudut bawah tabel: sesudah apply() agar tidak tertimpa.
                if (cards) {
                    h.view.background = theme.card(16f)
                    (h.view.layoutParams as LinearLayout.LayoutParams).bottomMargin = Ui.dp(activity, 8)
                } else {
                    h.view.background = theme.tableRow(i, last = i == shown.lastIndex)
                }
                holders[e.id] = h
                queueContainer.addView(h.view)
            }
        }
        shown.forEach { e -> holders[e.id]?.let { bind(it, e) } }
        onQueueChanged(all)
    }

    private fun bind(h: RowHolder, e: DownloadEntry) {
        val host = try { URI(e.url).host.orEmpty() } catch (ex: Exception) { "" }
        h.name.text = e.outputName ?: e.fileName
        h.meta.text = buildString {
            append(e.status.label)
            if (host.isNotEmpty()) append(" • ").append(host)
            if (e.target != DownloadTarget.AUTO) append(" • ").append(e.target.label)
            providerLabel(e.provider)?.let { append(" • via ").append(it) }
            if (e.sha256 != null) append(" • sha256 terverifikasi")
        }
        h.dot.imageTintList = ColorStateList.valueOf(colorFor(e.status))

        // Progres: batang hanya saat berjalan/verifikasi/dijeda.
        val showBar = e.status == DownloadStatus.RUNNING || e.status == DownloadStatus.RESOLVING || e.status == DownloadStatus.VERIFYING || e.status == DownloadStatus.PAUSED
        h.progress.visibility = if (showBar) View.VISIBLE else View.GONE
        if (showBar) {
            val pct = e.progressPercent
            val indeterminate = e.status == DownloadStatus.VERIFYING || e.status == DownloadStatus.RESOLVING || (pct < 0 && e.status == DownloadStatus.RUNNING)
            h.progress.isIndeterminate = indeterminate
            if (!indeterminate) h.progress.progress = pct.coerceAtLeast(0)
            h.progress.progressTintList = ColorStateList.valueOf(ThemeManager.accentFor("downloader"))
            h.progress.progressBackgroundTintList = ColorStateList.valueOf(theme.colors.outline)
            h.progress.indeterminateTintList = ColorStateList.valueOf(ThemeManager.accentFor("downloader"))
        }

        h.detail.text = detailFor(e)
        h.detail.visibility = if (h.detail.text.isNullOrEmpty()) View.GONE else View.VISIBLE
        h.detail.setTextColor(if (e.status == DownloadStatus.FAILED) theme.colors.bad else theme.colors.muted)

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
        h.view.setOnClickListener { showActions(e) }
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

    private fun detailFor(e: DownloadEntry): String? = when (e.status) {
        DownloadStatus.RUNNING -> when {
            e.bytesTotal == 100L && e.strategy == "termux-bridge-job" -> "Worker Termux ${e.bytesDone}%"
            e.bytesTotal > 0 -> "${DownloadFormat.bytes(e.bytesDone)} / ${DownloadFormat.bytes(e.bytesTotal)} · ${e.progressPercent}%"
            e.bytesDone > 0 -> DownloadFormat.bytes(e.bytesDone)
            else -> e.log ?: "Menyambung…"
        }
        DownloadStatus.RESOLVING -> e.log ?: "Mencari tautan media…"
        DownloadStatus.PAUSED ->
            if (e.bytesDone > 0) "Dijeda di ${DownloadFormat.bytes(e.bytesDone)}" else "Dijeda"
        DownloadStatus.VERIFYING -> "Memeriksa SHA-256 & isi arsip…"
        DownloadStatus.QUEUED -> e.error
        DownloadStatus.FAILED -> e.log?.let { "$it\n${e.error.orEmpty()}".trim() } ?: e.error
        DownloadStatus.DONE -> e.log?.let { "$it → Disimpan" } ?: e.error ?: e.bytesTotal.takeIf { it > 0 }?.let { DownloadFormat.bytes(it) }
        DownloadStatus.CANCELED -> null
    }

    private fun actionLabel(e: DownloadEntry): String? = when (e.status) {
        DownloadStatus.DONE -> if (e.outputUri != null) "Buka" else null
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
                    AlertDialog.Builder(activity).setTitle("Alasan gagal").setMessage(e.error).setPositiveButton("Tutup", null).show()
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
            add("Export bundle (.zip)") { exportBundle("dl-" + e.id) }
            add("Catatan") { activity.startActivity(NotesScreen.intentFor(activity, assetId = "dl-" + e.id)) }
        } else if (e.status != DownloadStatus.CANCELED) {
            add("Catatan draft") { activity.startActivity(NotesScreen.intentFor(activity, sourceUrl = e.url)) }
        }
        if (!e.log.isNullOrEmpty() || e.error != null) add("Diagnostik") { showLog(e) }
        if (engine.pickerOffers.get(e.id).isNotEmpty()) add("Pilih item lain") { showPicker(e) }
        add("Hapus dari daftar") { scheduler.remove(e.id) }
        AlertDialog.Builder(activity)
            .setTitle(e.outputName ?: e.fileName)
            .setItems(labels.toTypedArray()) { _, which -> actions[which]() }
            .show()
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
        val sheet = Sheet(activity, "Diagnostik")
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

    private fun toast(msg: String) = Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()

    private companion object {
        const val MAX_SHOWN = 50
        const val RENDER_INTERVAL_MS = 250L
        val URL_REGEX = Regex("https?://\\S+", RegexOption.IGNORE_CASE)
    }
}
