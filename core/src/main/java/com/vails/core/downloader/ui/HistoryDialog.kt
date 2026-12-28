package com.vails.core.downloader.ui

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.vails.core.downloader.DownloadDraft
import com.vails.core.downloader.DownloadEngine
import com.vails.core.downloader.DownloadEntry
import com.vails.core.downloader.DownloadStatus
import com.vails.core.downloader.engine.AddResult
import com.vails.core.ui.VailsDialog
import com.vails.core.ui.VailsToast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Riwayat unduhan dari daftar antrean: filter menurut status dan unduh ulang. */
object HistoryDialog {
    private val filters: List<Pair<String, DownloadStatus?>> = listOf(
        "Semua" to null,
        "Selesai" to DownloadStatus.DONE,
        "Gagal" to DownloadStatus.FAILED,
        "Dibatalkan" to DownloadStatus.CANCELED,
    )

    fun open(activity: Activity) {
        val labels: Array<CharSequence> = (filters.map { it.first } + "Cari…" + "Hasil konversi & ekspor").toTypedArray()
        VailsDialog.Builder(activity)
            .setTitle("Riwayat")
            .setItems(labels) { _, i -> when {
                    i < filters.size -> list(activity, filters[i].second)
                    i == filters.size -> search(activity)
                    else -> results(activity)
                }
            }
            .setNegativeButton("Tutup", null)
            .show()
    }

    /** Diambil dari berkas yang masih ada di folder hasil aplikasi. */
    private fun results(activity: Activity) {
        val folders = listOfNotNull(
            File(activity.filesDir, "library/converted"),
            File(activity.filesDir, "export"),
            activity.getExternalFilesDir(null)?.let { File(it, "Export") },
        )
        val files = folders.flatMap { dir -> dir.listFiles().orEmpty().filter { it.isFile } }
            .sortedByDescending { it.lastModified() }
            .take(50)
        if (files.isEmpty()) {
            VailsToast.show(activity, "Belum ada hasil")
            return
        }
        val date = SimpleDateFormat("d MMM HH:mm", Locale("id"))
        val labels: Array<CharSequence> = files.map {
            val kind = if (it.parentFile?.name == "converted") "Konversi" else "Ekspor"
            "${it.name}\n$kind · ${date.format(Date(it.lastModified()))}"
        }.toTypedArray()
        VailsDialog.Builder(activity)
            .setTitle("Hasil konversi & ekspor")
            .setItems(labels) { _, i -> share(activity, files[i]) }
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun share(activity: Activity, file: File) {
        try {
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", file)
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"
            val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            send.clipData = ClipData.newRawUri(file.name, uri)
            activity.startActivity(Intent.createChooser(send, "Bagikan"))
        } catch (e: Exception) {
            VailsToast.show(activity, "Berkas tidak bisa dibagikan")
        }
    }

    private fun search(activity: Activity) {
        val input = android.widget.EditText(activity).apply {
            hint = "Nama berkas atau tautan"
            setSingleLine()
        }
        VailsDialog.Builder(activity)
            .setTitle("Cari riwayat")
            .setView(input)
            .setPositiveButton("Cari") { _, _ -> list(activity, null, input.text.toString().trim()) }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun list(activity: Activity, status: DownloadStatus?, query: String = "") {
        val items = DownloadEngine.get(activity).store.list()
            .filter { it.status.isTerminal && (status == null || it.status == status) }
            .filter { query.isEmpty() || (it.outputName ?: it.fileName).contains(query, true) || it.url.contains(query, true) }
            .sortedByDescending { it.createdAt }
            .take(50)
        if (items.isEmpty()) {
            VailsToast.show(activity, if (query.isEmpty()) "Belum ada riwayat" else "Tidak ditemukan")
            return
        }
        val date = SimpleDateFormat("d MMM HH:mm", Locale("id"))
        val labels: Array<CharSequence> = items.map {
            "${it.outputName ?: it.fileName}\n${it.status.label} · ${date.format(Date(it.createdAt))}"
        }.toTypedArray()
        VailsDialog.Builder(activity)
            .setTitle("Riwayat")
            .setItems(labels) { _, i -> detail(activity, items[i]) }
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun detail(activity: Activity, e: DownloadEntry) {
        VailsDialog.Builder(activity)
            .setTitle(e.outputName ?: e.fileName)
            .setMessage(e.url + (e.error?.let { "\n\n$it" } ?: ""))
            .setPositiveButton("Unduh ulang") { _, _ ->
                val result = DownloadEngine.get(activity).scheduler.enqueue(DownloadDraft(e.url, e.sha256, e.target))
                val text = when (result) {
                    is AddResult.Added -> "Ditambahkan ke antrean"
                    is AddResult.Duplicate -> "Sudah ada di antrean"
                    is AddResult.Invalid -> result.reason
                    AddResult.Full -> "Antrean penuh"
                }
                VailsToast.show(activity, text)
            }
            .setNegativeButton("Tutup", null)
            .show()
    }
}
