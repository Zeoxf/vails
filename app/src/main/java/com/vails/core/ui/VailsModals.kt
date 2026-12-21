package com.vails.core.ui

import android.app.Activity
import android.content.DialogInterface
import android.text.InputType
import android.widget.EditText

/** Pintu tunggal modal Vails. Tema, sudut, dan inset keyboard ditangani [VailsDialog]. */
object VailsModalHost {
    fun confirm(activity: Activity, title: String, message: String? = null, yes: String = "Lanjut", onYes: () -> Unit) =
        VailsConfirmSheet(activity, title, message, yes, onYes).show()

    fun input(activity: Activity, title: String, initial: String = "", yes: String = "Simpan", onSubmit: (String) -> Unit) =
        VailsInputSheet(activity, title, initial, yes, onSubmit).show()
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

class VailsInputSheet(
    private val activity: Activity,
    private val title: String,
    private val initial: String,
    private val yes: String,
    private val onSubmit: (String) -> Unit,
) {
    fun show() {
        // Isian awal bisa berupa nama berkas/tautan: minta izin dulu saat Redaksi aktif.
        if (initial.isEmpty()) open() else Redaction.guard(activity) { open() }
    }

    private fun open() {
        if (activity.isFinishing || activity.isDestroyed) return
        val field = EditText(activity).apply {
            inputType = InputType.TYPE_CLASS_TEXT
            setText(initial)
            setSelection(text.length)
        }
        VailsDialog.Builder(activity)
            .setTitle(title)
            .setView(field)
            .setPositiveButton(yes, DialogInterface.OnClickListener { _, _ ->
                val value = field.text.toString().trim()
                if (value.isNotEmpty()) onSubmit(value)
            })
            .setNegativeButton("Batal", null)
            .show()
        field.requestFocus()
    }
}
