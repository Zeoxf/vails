package com.vails.core.diag

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import com.vails.contract.LogSanitizer
import com.vails.core.downloader.DownloadEntry
import com.vails.core.downloader.DownloadStatus
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * Log ringkas di memori (maks [MAX] baris) untuk debug Downloader/pustaka/build.
 * Tidak pernah ditulis ke disk. Semua keluaran ke pengguna lewat [report]/[copySanitized],
 * yang selalu melewati [LogSanitizer] (token, kunci API, email, path perangkat disamarkan).
 */
object DiagLog {
    private const val MAX = 300
    private val lines = ArrayDeque<String>()
    private val stamp = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Synchronized
    fun add(tag: String, message: String) {
        while (lines.size >= MAX) lines.removeFirst()
        lines.addLast("${stamp.format(Date())} [$tag] ${message.replace('\n', ' ').take(400)}")
    }

    @Synchronized
    fun snapshot(): List<String> = lines.toList()

    /** Dipanggil dari finish-listener scheduler. */
    fun downloadFinished(e: DownloadEntry) {
        val host = try { java.net.URI(e.url).host.orEmpty() } catch (ex: Exception) { "?" }
        when (e.status) {
            DownloadStatus.DONE -> add("dl", "DONE host=$host provider=${e.provider ?: "-"} size=${e.bytesTotal}")
            DownloadStatus.FAILED -> add("dl", "FAILED host=$host provider=${e.provider ?: "-"} reason=${e.error ?: "-"}")
            else -> Unit
        }
    }

    /** Teks laporan SUDAH disanitasi. */
    fun report(context: Context): String {
        val header = buildString {
            appendLine("Vails ${versionName(context)} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("Entri log: ${snapshot().size}")
            appendLine("---")
        }
        val body = snapshot().joinToString("\n")
        return LogSanitizer.sanitize(header + body)
    }

    /** Salin laporan tersanitasi ke clipboard. */
    fun copySanitized(context: Context): Boolean = try {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Vails sanitized log", report(context)))
        true
    } catch (e: Exception) {
        false
    }

    @Suppress("DEPRECATION")
    private fun versionName(context: Context): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
    } catch (e: Exception) {
        "?"
    }
}
