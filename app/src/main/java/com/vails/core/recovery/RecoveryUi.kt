package com.vails.core.recovery

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import com.vails.core.ui.VailsDialog

/** Antarmuka pemulihan. Jatuh ke dialog sistem bila dialog bertema gagal. */
object RecoveryUi {
    internal val NAMES = listOf("downloader", "viewer", "converter", "editor", "art", "theme")

    fun show(activity: Activity, module: String?, onRetry: (List<String>) -> Unit) {
        val blocked = NAMES.filter { Recovery.blocked(it) }
        val targets = (blocked + listOfNotNull(module?.takeIf { it in NAMES })).distinct()
        val message = buildString {
            if (Recovery.report.safeMode) append("Mode aman: aplikasi berulang kali berhenti saat dibuka.\n\n")
            if (module != null) append("Masalah terakhir: $module.\n")
            if (blocked.isNotEmpty()) append("Dinonaktifkan sementara: ${blocked.joinToString()}.\n")
            append("Data Anda tidak dihapus.")
        }
        val copy = {
            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Vails crash journal", Recovery.journalReport()))
        }
        val retry = {
            targets.forEach(Recovery::retry)
            onRetry(targets)
        }
        try {
            val b = VailsDialog.Builder(activity).setTitle("Pemulihan").setMessage(message)
                .setNeutralButton("Salin laporan") { _, _ -> copy() }
                .setNegativeButton("Tutup", null)
            if (targets.isNotEmpty()) b.setPositiveButton("Coba lagi") { _, _ -> retry() }
            b.show()
        } catch (e: Exception) {
            val b = AlertDialog.Builder(activity).setTitle("Pemulihan").setMessage(message)
                .setNeutralButton("Salin laporan") { _, _ -> copy() }
                .setNegativeButton("Tutup", null)
            if (targets.isNotEmpty()) b.setPositiveButton("Coba lagi") { _, _ -> retry() }
            b.show()
        }
    }
}
