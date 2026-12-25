package com.vails.core.downloader.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import com.vails.contract.SecurityUtils
import com.vails.contract.VailsFiles
import com.vails.core.downloader.DownloadEntry
import com.vails.core.downloader.DownloadMime
import com.vails.core.library.AssetRecord
import com.vails.core.library.ChecksumStatus
import com.vails.core.library.Library
import com.vails.core.ui.Redaction
import com.vails.core.ui.Severity
import com.vails.core.ui.VailsSheet
import com.vails.core.ui.VailsToast
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipFile

/** Alat berkas hasil unduhan: verifikasi ulang SHA-256, Archive Guard (ZIP), dan daftar duplikat. */
class FileTools(private val activity: Activity, private val onTrash: (String) -> Unit) {

    // ------------------------------------------------------------------ checksum

    fun checksum(e: DownloadEntry) {
        val uri = e.outputUri ?: return
        VailsToast.show(activity, "Menghitung SHA-256…")
        background({ open(uri).use { sha256(it) } }) { actual ->
            val id = "dl-" + e.id
            val record = Library.index.record(id)
            val expected = (e.sha256 ?: record?.asset?.sha256)?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            val verdict = when (expected) {
                null -> "Belum ada pembanding. Nilai ini disimpan untuk pemeriksaan berikutnya."
                actual -> "Cocok: berkas tidak berubah."
                else -> "TIDAK cocok. Berkas berubah atau rusak."
            }
            if (record != null) {
                val updated = if (expected == null) record.copy(asset = record.asset.copy(sha256 = actual)) else record
                Library.index.put(
                    updated.copy(
                        checksumStatus = when (expected) {
                            null -> ChecksumStatus.UNKNOWN
                            actual -> ChecksumStatus.VERIFIED
                            else -> ChecksumStatus.MISMATCH
                        },
                    ),
                )
            }
            VailsSheet(activity, "SHA-256").apply {
                text(verdict)
                text(actual, 12f).setTextIsSelectable(true)
            }.show()
        }
    }

    // ------------------------------------------------------------------ Archive Guard

    fun isZip(e: DownloadEntry): Boolean = (e.outputName ?: e.fileName).endsWith(".zip", ignoreCase = true)

    /** Pratinjau daftar entri; ekstraksi baru dilakukan bila pengguna memintanya. */
    fun inspectZip(e: DownloadEntry) {
        val uri = e.outputUri ?: return
        VailsToast.show(activity, "Memeriksa arsip…")
        background({
            val copy = copyToCache(uri)
            try {
                ZipFile(copy).use { zip ->
                    val probe = File(activity.cacheDir, "zip-probe")
                    var count = 0
                    var bytes = 0L
                    var unsafe = 0
                    val names = ArrayList<String>()
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        if (++count > SecurityUtils.MAX_ZIP_ENTRIES) throw IOException("Terlalu banyak entri")
                        if (entry.size > 0) bytes += entry.size
                        try {
                            SecurityUtils.safeResolve(probe, entry.name)
                        } catch (ex: SecurityException) {
                            unsafe++
                        }
                        if (names.size < PREVIEW_LIMIT) names += entry.name
                    }
                    Report(count, bytes, unsafe, names)
                }
            } finally {
                copy.delete()
            }
        }) { report ->
            VailsSheet(activity, "Isi arsip").apply {
                text("${report.count} entri · ${report.bytes / 1024} KB setelah diekstrak")
                val tooBig = report.bytes > SecurityUtils.MAX_ZIP_TOTAL_BYTES
                if (report.unsafe > 0) text("${report.unsafe} entri berbahaya (keluar folder). Ekstraksi ditolak.")
                if (tooBig) text("Melebihi batas 512 MB. Ekstraksi ditolak.")
                text(report.names.joinToString("\n") { Redaction.name(activity, it) }, 12f)
                if (report.count > report.names.size) text("… dan ${report.count - report.names.size} lainnya", 12f)
                if (report.unsafe == 0 && !tooBig && report.count > 0) button("Ekstrak") { extract(e) }
            }.show()
        }
    }

    private fun extract(e: DownloadEntry) {
        val uri = e.outputUri ?: return
        VailsToast.show(activity, "Mengekstrak…")
        background({
            val base = activity.getExternalFilesDir("Export") ?: throw IOException("Penyimpanan tidak tersedia")
            val dest = File(base, "unzip-" + e.id + "-" + System.currentTimeMillis())
            val copy = copyToCache(uri)
            try {
                SecurityUtils.extractZipSafely(copy, dest)
            } catch (ex: Exception) {
                dest.deleteRecursively()
                throw ex
            } finally {
                copy.delete()
            }
            dest.walkTopDown().filter { it.isFile }.take(PREVIEW_LIMIT).toList()
        }) { files ->
            VailsSheet(activity, "Hasil ekstraksi").apply {
                text("Ketuk berkas untuk membagikan atau menyimpannya.", 12f)
                files.forEach { file -> button(Redaction.name(activity, file.name)) { share(file) } }
            }.show()
        }
    }

    private fun share(file: File) {
        try {
            val send = Intent(Intent.ACTION_SEND)
                .setType(DownloadMime.resolve(null, file.name))
                .putExtra(Intent.EXTRA_STREAM, VailsFiles.uriFor(activity, file))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            activity.startActivity(Intent.createChooser(send, "Bagikan"))
        } catch (ex: Exception) {
            VailsToast.show(activity, "Tidak bisa membagikan berkas", Severity.DANGER)
        }
    }

    // ------------------------------------------------------------------ duplikat

    /** Kelompok aset dengan SHA-256 sama, lalu yang URL-nya sama. Aset di Sampah diabaikan. */
    fun duplicates() {
        val records = Library.index.all().filterNot { Library.trash.contains(it.asset.id) }
        val bySha = records.filter { !it.asset.sha256.isNullOrBlank() }.groupBy { it.asset.sha256!!.lowercase() }
        val byUrl = records.filter { !it.urlKey.isNullOrBlank() }.groupBy { it.urlKey!! }
        val groups = LinkedHashMap<Set<String>, Pair<String, List<AssetRecord>>>()
        fun add(why: String, list: List<AssetRecord>) {
            if (list.size > 1) groups.getOrPut(list.map { it.asset.id }.toSet()) { why to list }
        }
        bySha.values.forEach { add("Isi identik (SHA-256)", it) }
        byUrl.values.forEach { add("URL sumber sama", it) }
        val sheet = VailsSheet(activity, "Duplikat")
        if (groups.isEmpty()) sheet.text("Tidak ada duplikat.")
        groups.values.forEach { (why, list) ->
            sheet.text(why)
            list.forEach { r ->
                val a = r.asset
                val info = "${a.sizeBytes / 1024} KB · ${a.durationMs / 1000} dtk"
                sheet.button(Redaction.name(activity, a.title) + " · " + info) { confirmTrash(a.id) }
            }
        }
        sheet.show()
    }

    private fun confirmTrash(id: String) {
        VailsSheet(activity, "Pindahkan salinan ini ke Sampah?").apply {
            button("Pindahkan") { onTrash(id) }
            button("Batal") {}
        }.show()
    }

    // ------------------------------------------------------------------ bantu

    private class Report(val count: Int, val bytes: Long, val unsafe: Int, val names: List<String>)

    private fun open(uri: String): InputStream =
        activity.contentResolver.openInputStream(Uri.parse(uri)) ?: throw IOException("Berkas tidak bisa dibuka")

    private fun sha256(input: InputStream): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            md.update(buf, 0, n)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun copyToCache(uri: String): File {
        val file = File.createTempFile("guard", ".zip", activity.cacheDir)
        try {
            open(uri).use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > SecurityUtils.MAX_ZIP_TOTAL_BYTES) throw IOException("Arsip lebih dari 512 MB")
                        out.write(buf, 0, n)
                    }
                }
            }
        } catch (ex: Exception) {
            file.delete()
            throw ex
        }
        return file
    }

    private fun <T> background(work: () -> T, done: (T) -> Unit) {
        Thread {
            val result = runCatching(work)
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                result.fold(done) { VailsToast.show(activity, "Gagal: ${it.message}", Severity.DANGER) }
            }
        }.start()
    }

    private companion object {
        const val PREVIEW_LIMIT = 100
    }
}
