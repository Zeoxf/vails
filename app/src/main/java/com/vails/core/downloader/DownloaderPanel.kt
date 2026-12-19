package com.vails.core.downloader

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.vails.contract.ModuleActions
import com.vails.contract.ModuleId
import com.vails.contract.ModulePayload
import com.vails.contract.ModuleRouter
import com.vails.contract.VailsFiles
import com.vails.core.R
import com.vails.core.ui.Ui
import java.io.File
import java.net.URI

/**
 * Isi modul Downloader (input URL, chip format/kualitas, tombol Queue, daftar antrean).
 * Dipakai oleh beranda ([com.vails.core.MainActivity]) dan [DownloaderScreen].
 *
 * Batas arsitektur: panel ini bagian dari core/. Membuka hasil ke Viewer HANYA lewat [ModuleRouter].
 */
class DownloaderPanel(
    private val activity: Activity,
    private val router: ModuleRouter,
    private val onQueueChanged: (List<DownloadEntry>) -> Unit = {},
) {
    val root: View = LayoutInflater.from(activity).inflate(R.layout.view_downloader_panel, null, false)

    private val store = DownloadStore(File(activity.filesDir, "downloads_queue.json"))
    private val inflater = LayoutInflater.from(activity)

    private val etUrl: EditText = root.findViewById(R.id.etUrl)
    private val etSha: EditText = root.findViewById(R.id.etSha)
    private val tvAdvanced: TextView = root.findViewById(R.id.tvAdvanced)
    private val chipsFormat: LinearLayout = root.findViewById(R.id.chipsFormat)
    private val chipsQuality: LinearLayout = root.findViewById(R.id.chipsQuality)
    private val queueContainer: LinearLayout = root.findViewById(R.id.queueContainer)
    private val tvEmpty: TextView = root.findViewById(R.id.tvQueueEmpty)
    private val tvCount: TextView = root.findViewById(R.id.tvQueueCount)

    private var format: String = DownloadOptions.AUTO
    private var quality: String = DownloadOptions.qualitiesFor(DownloadOptions.AUTO).first()

    init {
        buildFormatChips()
        buildQualityChips()

        root.findViewById<View>(R.id.btnPaste).setOnClickListener { pasteFromClipboard(focus = false) }
        root.findViewById<View>(R.id.btnQueue).setOnClickListener { onQueue() }
        tvAdvanced.setOnClickListener {
            val show = etSha.visibility != View.VISIBLE
            etSha.visibility = if (show) View.VISIBLE else View.GONE
            tvAdvanced.text = (if (show) "▾ " else "") + activity.getString(R.string.advanced_sha)
            if (show) etSha.requestFocus()
        }
        etUrl.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                onQueue()
                true
            } else {
                false
            }
        }
        refresh()
    }

    // ------------------------------------------------------------------ aksi publik

    /** Tempel tautan https dari clipboard ke kolom URL (dipanggil tombol Tempel & pintasan Paste URL). */
    fun pasteFromClipboard(focus: Boolean) {
        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = cm.primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)
            ?.coerceToText(activity)
            ?.toString()
            .orEmpty()
        val url = URL_REGEX.find(text)?.value
        if (url == null) {
            toast("Clipboard tidak berisi tautan")
            return
        }
        etUrl.setText(url)
        etUrl.setSelection(etUrl.text.length)
        if (focus) etUrl.requestFocus()
        if (!url.startsWith("https://", ignoreCase = true)) toast("Hanya tautan https:// yang bisa diantrekan")
    }

    fun refresh() {
        val all = store.list().sortedByDescending { it.createdAt }
        queueContainer.removeAllViews()
        tvEmpty.visibility = if (all.isEmpty()) View.VISIBLE else View.GONE
        tvCount.text = when {
            all.isEmpty() -> ""
            all.size > MAX_SHOWN -> "$MAX_SHOWN terbaru dari ${all.size}"
            else -> "${all.size} item"
        }
        all.take(MAX_SHOWN).forEach { queueContainer.addView(rowFor(it)) }
        onQueueChanged(all)
    }

    // ------------------------------------------------------------------ chip

    private fun buildFormatChips() {
        chipsFormat.removeAllViews()
        DownloadOptions.FORMATS.forEach { label ->
            chipsFormat.addView(chip(label, label == format) {
                format = label
                quality = DownloadOptions.qualitiesFor(format).first()
                buildFormatChips()
                buildQualityChips()
            })
        }
    }

    private fun buildQualityChips() {
        chipsQuality.removeAllViews()
        DownloadOptions.qualitiesFor(format).forEach { label ->
            chipsQuality.addView(chip(label, label == quality) {
                quality = label
                buildQualityChips()
            })
        }
    }

    private fun chip(label: String, selected: Boolean, onClick: () -> Unit): TextView =
        TextView(activity).apply {
            text = label
            textSize = 13f
            gravity = android.view.Gravity.CENTER
            isSelected = selected
            isClickable = true
            isFocusable = true
            setBackgroundResource(R.drawable.bg_chip)
            setTextColor(activity.getColorStateList(R.color.chip_text))
            val h = Ui.dp(activity, 16)
            val v = Ui.dp(activity, 9)
            setPadding(h, v, h, v)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = Ui.dp(activity, 8) }
            setOnClickListener { onClick() }
        }

    // ------------------------------------------------------------------ antrean

    private fun onQueue() {
        when (val r = store.add(etUrl.text.toString(), etSha.text.toString(), format, quality)) {
            is DownloadStore.AddResult.Added -> {
                etUrl.text.clear()
                etSha.text.clear()
                hideKeyboard()
                toast("Ditambahkan: ${r.entry.fileName}")
            }
            is DownloadStore.AddResult.Duplicate -> toast("URL ini sudah ada di antrean")
            is DownloadStore.AddResult.Invalid -> toast(r.reason)
            DownloadStore.AddResult.Full -> toast("Antrean penuh (maks ${DownloadStore.MAX_ENTRIES})")
        }
        refresh()
    }

    private fun rowFor(e: DownloadEntry): View {
        val row = inflater.inflate(R.layout.item_queue, queueContainer, false)
        val host = try { URI(e.url).host.orEmpty() } catch (ex: Exception) { "" }

        row.findViewById<TextView>(R.id.tvName).text = e.fileName
        row.findViewById<TextView>(R.id.tvMeta).text = buildString {
            append(e.status.label)
            if (host.isNotEmpty()) append(" • ").append(host)
            e.format?.let { append(" • ").append(it) }
            e.quality?.takeIf { it != "Asli" }?.let { append(" ").append(it) }
            if (e.sha256 != null) append(" • sha256 ✓")
        }
        row.findViewById<ImageView>(R.id.imgStatus).imageTintList =
            ColorStateList.valueOf(activity.getColor(colorFor(e.status)))

        val open = row.findViewById<View>(R.id.btnOpen)
        if (e.status == DownloadStatus.DONE) {
            open.visibility = View.VISIBLE
            open.setOnClickListener { openInViewer(e) }
        }
        row.setOnClickListener { showActions(e) }
        return row
    }

    private fun colorFor(s: DownloadStatus): Int = when (s) {
        DownloadStatus.QUEUED -> R.color.vails_primary
        DownloadStatus.RUNNING -> R.color.vails_accent
        DownloadStatus.DONE -> R.color.vails_ok
        DownloadStatus.FAILED -> R.color.vails_bad
        DownloadStatus.CANCELED -> R.color.vails_muted
    }

    private fun showActions(e: DownloadEntry) {
        val labels = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()
        if (e.status == DownloadStatus.DONE) {
            labels += "Buka di Viewer"
            actions += { openInViewer(e) }
        }
        labels += if (e.status == DownloadStatus.QUEUED) "Batalkan" else "Antrekan ulang"
        actions += {
            store.setStatus(
                e.id,
                if (e.status == DownloadStatus.QUEUED) DownloadStatus.CANCELED else DownloadStatus.QUEUED,
            )
            refresh()
        }
        labels += "Hapus"
        actions += {
            store.remove(e.id)
            refresh()
        }
        AlertDialog.Builder(activity)
            .setTitle(e.fileName)
            .setItems(labels.toTypedArray()) { _, which -> actions[which]() }
            .show()
    }

    /** Hasil unduhan -> Viewer, hanya lewat ModuleRouter. URI divalidasi VailsFiles (anti path-escape). */
    private fun openInViewer(e: DownloadEntry) {
        val file = File(VailsFiles.downloadsDir(activity), e.fileName)
        if (!file.isFile) {
            toast("Berkas hasil belum ada di folder Download")
            return
        }
        val uri = try {
            VailsFiles.uriFor(activity, file)
        } catch (ex: IllegalArgumentException) {
            toast(ex.message ?: "Berkas tidak boleh dibagikan")
            return
        }
        Ui.report(
            activity,
            router.route(
                ModuleId.VIEWER,
                ModulePayload(ModuleActions.OPEN, listOf(uri), mapOf("source" to "downloader")),
            ),
        )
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
        val URL_REGEX = Regex("https?://\\S+", RegexOption.IGNORE_CASE)
    }
}
