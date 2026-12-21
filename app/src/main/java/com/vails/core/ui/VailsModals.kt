package com.vails.core.ui

import android.app.Activity
import android.content.DialogInterface

/** Pintu tunggal modal Vails. Tema, sudut, dan inset keyboard ditangani [VailsDialog]. */
object VailsModalHost {
    fun confirm(activity: Activity, title: String, message: String? = null, yes: String = "Lanjut", onYes: () -> Unit) =
        VailsConfirmSheet(activity, title, message, yes, onYes).show()

    /** Satu isian, memakai [VailsInputSheet]. Isian awal bisa sensitif, jadi dijaga Redaksi. */
    fun input(activity: Activity, title: String, initial: String = "", yes: String = "Simpan", onSubmit: (String) -> Unit) {
        val open = {
            VailsInputSheet(activity, title).field(title, initial).show(yes) { values ->
                if (values[0].isEmpty()) "Isian masih kosong" else { onSubmit(values[0]); null }
            }
        }
        if (initial.isEmpty()) open() else Redaction.guard(activity) { open() }
    }
}

class VailsConfirmSheet(
    private val activity: Activity,
    private val title: String,
    private val message: String?,
    private val yes: String,
    private val onYes: () -> Unit,
) {
    fun show() {
        if (activity.isFinishing || activity.isDestroyed) return
        VailsDialog.Builder(activity)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(yes, DialogInterface.OnClickListener { _, _ -> onYes() })
            .setNegativeButton("Batal", null)
            .show()
    }
}
