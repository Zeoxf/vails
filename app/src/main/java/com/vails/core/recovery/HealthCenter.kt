package com.vails.core.recovery

import android.app.Activity
import android.content.DialogInterface
import android.widget.TextView
import com.vails.core.ui.VailsDialog
import com.vails.core.ui.VailsToast
import java.text.DateFormat
import java.util.Date

/** Module Health Center: status, laporan, dan pemulihan manual per modul. Tidak menghapus data pengguna. */
object HealthCenter {
    fun show(activity: Activity, onRetry: (String) -> Unit, onDisable: (String) -> Unit) {
        val names = RecoveryUi.NAMES
        val labels = names.map { "$it  ·  ${Recovery.moduleState(it).name}" }.toTypedArray()
        VailsDialog.Builder(activity).setTitle("Module Health Center")
            .setItems(labels, DialogInterface.OnClickListener { _, i -> detail(activity, names[i], onRetry, onDisable) })
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun detail(activity: Activity, module: String, onRetry: (String) -> Unit, onDisable: (String) -> Unit) {
        val last = Recovery.entries(module).lastOrNull()
        val message = buildString {
            append("Status: ${Recovery.moduleState(module).name}\n")
            append("Jumlah kegagalan: ${Recovery.failureCount(module)}")
            Recovery.quarantineReason(module)?.let { append("\nAlasan karantina: $it") }
            if (last != null) {
                append("\nCrash terakhir: ${DateFormat.getDateTimeInstance().format(Date(last.at))}")
                append("\nOperasi: ${last.operation}\n${last.stack.lineSequence().first().take(200)}")
            }
        }
        val actions = arrayOf<CharSequence>(
            "Coba lagi", "Tetap nonaktifkan", "Lihat laporan crash", "Hapus riwayat yang sudah selesai",
        )
        VailsDialog.Builder(activity).setTitle(module).setMessage(message)
            .setItems(actions, DialogInterface.OnClickListener { _, i ->
                Recovery.guard("app", "health center") {
                    when (i) {
                        0 -> { Recovery.retry(module); onRetry(module) }
                        1 -> { Recovery.disable(module); onDisable(module) }
                        2 -> report(activity, module)
                        else -> VailsToast.show(
                            activity.applicationContext,
                            if (Recovery.clearResolved(module)) "Riwayat $module dihapus" else "Modul masih ditahan; riwayat disimpan",
                        )
                    }
                }
            })
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun report(activity: Activity, module: String) {
        val text = TextView(activity).apply {
            text = Recovery.moduleReport(module)
            textSize = 11f
            setTextIsSelectable(true)
        }
        VailsDialog.Builder(activity).setTitle("Laporan $module")
            .setView(text)
            .setNegativeButton("Tutup", null)
            .show()
    }
}
