package com.vails.core.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import com.vails.contract.EngineAvailability
import com.vails.contract.EngineStatus
import com.vails.contract.ModuleRouter

/** Diagnostik mesin FFmpeg, dipakai bersama oleh header semua modul. */
object EngineSheet {
    /** [blockedAction] menggantikan tombol "Perbaiki" saat sistem menolak pustaka. */
    fun show(activity: Activity, blockedAction: Pair<String, () -> Unit>? = null) {
        val r = EngineAvailability.check(activity)
        val message = when (r.status) {
            EngineStatus.READY -> "Pustaka termuat. Konversi FFmpeg dijalankan di perangkat."
            EngineStatus.INSTALLED -> "Belum diuji muat. Pengujian berjalan saat Converter dibuka."
            EngineStatus.NOT_INSTALLED -> "Pasang lewat menu Impor Paket."
            EngineStatus.NEEDS_UPDATE, EngineStatus.BROKEN -> "${r.detail ?: r.status.label}. Pasang ulang lewat Impor Paket."
            EngineStatus.INSTALLED_BLOCKED_BY_OS -> "${r.detail}\n\nAlternatif: aktifkan Termux Bridge (docs/BRIDGE.md), atau bangun APK dengan AAR FFmpegKit sebagai dependensi."
        }
        val action = blockedAction?.takeIf { r.status == EngineStatus.INSTALLED_BLOCKED_BY_OS }
            ?: ("Perbaiki" to { Ui.report(activity, ModuleRouter(activity).openPackageManager()) })
        VailsDialog.Builder(activity).setTitle("FFmpeg · ${r.status.label}").setMessage(message)
            .setNegativeButton("Tutup", null)
            .setNeutralButton("Salin Log Tersensor") { _, _ ->
                val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Diagnostik Vails", EngineAvailability.diagnostics(activity)))
                VailsToast.show(activity, "Log tersensor disalin", Severity.SUCCESS)
            }
            .setPositiveButton(action.first) { _, _ -> action.second() }
            .show()
    }
}
