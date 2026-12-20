package com.vails.core.theme

import android.app.Activity
import android.app.AlertDialog
import android.widget.EditText
import android.widget.Toast

/**
 * Per-Module Accent Override (1.1.8): ubah warna indikator satu modul (progress, seekbar, subjudul)
 * tanpa mengubah seluruh tema. Kosongkan/Reset = kembali ke aksen tema.
 */
object ModuleAccentDialog {
    private val MODULES = listOf("viewer" to "Viewer", "downloader" to "Downloader", "notes" to "Catatan")

    fun show(activity: Activity) {
        val labels = MODULES.map { (id, name) ->
            val over = ModuleAccentPrefs.get(activity, id)
            name + "  ·  " + (over?.let { "#%06X".format(it and 0xFFFFFF) + " (kustom)" } ?: "ikut tema")
        }.toTypedArray()
        AlertDialog.Builder(activity)
            .setTitle("Aksen per modul")
            .setItems(labels) { _, i -> edit(activity, MODULES[i].first, MODULES[i].second) }
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun edit(activity: Activity, moduleId: String, name: String) {
        val input = EditText(activity).apply {
            hint = "#RRGGBB"
            setSingleLine()
            ModuleAccentPrefs.get(activity, moduleId)?.let { setText("#%06X".format(it and 0xFFFFFF)) }
        }
        AlertDialog.Builder(activity)
            .setTitle("Aksen $name")
            .setView(input)
            .setPositiveButton("Simpan") { _, _ ->
                val color = ModuleAccentPrefs.parse(input.text.toString())
                if (color == null) {
                    Toast.makeText(activity, "Format warna harus #RRGGBB", Toast.LENGTH_SHORT).show()
                } else {
                    ThemeManager.setModuleAccent(moduleId, color)
                }
            }
            .setNeutralButton("Reset") { _, _ -> ThemeManager.setModuleAccent(moduleId, null) }
            .setNegativeButton("Batal", null)
            .show()
    }
}
