package com.vails.core.downloader.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.vails.contract.ModuleResult
import com.vails.contract.ModuleRouter
import com.vails.core.R
import com.vails.core.downloader.DownloadDraft
import com.vails.core.downloader.exec.FallbackLauncher
import com.vails.core.downloader.DownloadEngine
import com.vails.core.downloader.DownloadEntry
import com.vails.core.downloader.DownloadStatus
import com.vails.core.downloader.DownloadSummary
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
    }

    private val renderRunnable = Runnable {
        pendingRender = false
        render(latest)
    }

    init {
        buildTargetChips()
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
        val url = com.vails.core.downloader.UrlClassifier.extractUrl(text)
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

    // ------------------------------------------------------------------ queue

    private fun onQueue() {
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
        AlertDialog.Builder(activity)
            .setTitle("Sudah pernah diunduh")
            .setMessage("\"${a.title}\" (${a.kind.label}) cocok dengan $why.\nPakai ulang berkas lama, atau tempel catatan ke berkas itu?")
            .setPositiveButton("Buka yang lama") { _, _ -> report(router.openAsset(a.id)) }
            .setNeutralButton("Catatan ke berkas lama") { _, _ -> activity.startActivity(NotesScreen.intentFor(activity, assetId = a.id)) }
            .setNegativeButton("Unduh lagi") { _, _ -> doEnqueue(draft) }
            .show()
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
            holders.clear()
            shown.forEachIndexed { i, e ->
                val h = RowHolder(inflater.inflate(R.layout.item_queue, queueContainer, false))
                theme.apply(h.view)
                // Zebra + sudut bawah tabel: sesudah apply() agar tidak tertimpa.
                h.view.background = theme.tableRow(i, last = i == shown.lastIndex)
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
        h.view.setOnClickListener { showActions(e) }
    }

    private fun providerLabel(id: String?): String? = when (id) {
        "direct-http" -> "HTTP"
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
            add("Catatan") { activity.startActivity(NotesScreen.intentFor(activity, assetId = "dl-" + e.id)) }
        } else if (e.status != DownloadStatus.CANCELED) {
            add("Catatan draft") { activity.startActivity(NotesScreen.intentFor(activity, sourceUrl = e.url)) }
        }
        if (!e.log.isNullOrEmpty()) add("Lihat log tahap") { showLog(e) }
        add("Hapus dari daftar") { scheduler.remove(e.id) }
        AlertDialog.Builder(activity)
            .setTitle(e.outputName ?: e.fileName)
            .setItems(labels.toTypedArray()) { _, which -> actions[which]() }
            .show()
    }

    private fun showLog(e: DownloadEntry) {
        val tail = if (e.status == DownloadStatus.DONE) " → Disimpan" else ""
        val text = (e.log.orEmpty() + tail) + (e.error?.takeIf { e.status == DownloadStatus.FAILED }?.let { "\n\n$it" } ?: "")
        AlertDialog.Builder(activity).setTitle("Log tahap").setMessage(text).setPositiveButton("Tutup", null).show()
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
