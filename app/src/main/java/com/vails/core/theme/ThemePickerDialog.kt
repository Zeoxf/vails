package com.vails.core.theme

import android.app.Activity
import android.app.AlertDialog
import android.widget.Toast

/**
 * Pemilih Theme Pack: ketuk tema = terapkan langsung (seluruh layar re-render lewat [ThemeManager]).
 * Tekan lama pada tema terpasang = hapus. Tombol "Impor…" memanggil [onImport] (pemilih berkas).
 */
object ThemePickerDialog {

    fun show(activity: Activity, onImport: () -> Unit) {
        val entries = ThemeManager.registry.scan()
        val activeId = ThemeManager.activeId
        val labels = entries.map { e ->
            buildString {
                append(e.spec.name)
                append("  ·  ").append(e.spec.author)
                append(if (e.builtin) "  ·  bawaan" else "  ·  terpasang")
                if (e.warnings.isNotEmpty()) append("  ·  ").append(e.warnings.size).append(" peringatan")
            }
        }.toTypedArray()
        val checked = entries.indexOfFirst { it.spec.id == activeId }.coerceAtLeast(0)

        val dialog = AlertDialog.Builder(activity)
            .setTitle("Theme Pack")
            .setSingleChoiceItems(labels, checked) { d, which ->
                val e = entries[which]
                if (!ThemeManager.select(e.spec.id)) {
                    Toast.makeText(activity, "Tema tidak ditemukan", Toast.LENGTH_SHORT).show()
                } else if (ThemeManager.followSystem) {
                    val slot = if (e.spec.dark) "gelap" else "terang"
                    val now = if (ThemeManager.isSystemNight) "gelap" else "terang"
                    Toast.makeText(
                        activity,
                        "Disimpan untuk mode $slot" + if (slot != now) " (HP sedang mode $now)" else "",
                        Toast.LENGTH_LONG,
                    ).show()
                }
                d.dismiss()
            }
            .setNeutralButton("Impor…") { _, _ -> onImport() }
            .setPositiveButton("Pratinjau…") { _, _ -> pickPreview(activity, entries) }
            .setNegativeButton("Aksen modul…") { _, _ -> ModuleAccentDialog.show(activity) }
            .create()
        dialog.show()

        dialog.listView?.setOnItemLongClickListener { _, _, pos, _ ->
            val e = entries[pos]
            when {
                e.builtin -> Toast.makeText(activity, "Tema bawaan tidak bisa dihapus", Toast.LENGTH_SHORT).show()
                else -> confirmDelete(activity, e, dialog)
            }
            true
        }
    }

    private fun confirmDelete(activity: Activity, e: ThemeEntry, parent: AlertDialog) {
        AlertDialog.Builder(activity)
            .setTitle("Hapus tema?")
            .setMessage("\"${e.spec.name}\" akan dihapus dari perangkat.")
            .setPositiveButton("Hapus") { _, _ ->
                if (ThemeManager.registry.delete(e.spec.id)) {
                    ThemeManager.reload()
                    parent.dismiss()
                    Toast.makeText(activity, "Tema dihapus", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(activity, "Gagal menghapus tema", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    // ---- Hot-Preview (1.1.8): lihat dulu, baru terapkan --------------------------------------

    private fun pickPreview(activity: Activity, entries: List<ThemeEntry>) {
        AlertDialog.Builder(activity)
            .setTitle("Pratinjau tema")
            .setItems(entries.map { it.spec.name }.toTypedArray()) { _, which ->
                val e = entries[which]
                if (!ThemeManager.startPreview(e.spec.id)) {
                    Toast.makeText(activity, "Tema tidak ditemukan", Toast.LENGTH_SHORT).show()
                } else {
                    confirmPreview(activity, entries, e)
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    /** Layar sudah memakai tema pratinjau; pilihan tersimpan baru berubah bila "Terapkan". */
    private fun confirmPreview(activity: Activity, entries: List<ThemeEntry>, e: ThemeEntry) {
        AlertDialog.Builder(activity)
            .setTitle("Pratinjau: " + e.spec.name)
            .setMessage("Tema ini hanya sementara sampai kamu menerapkannya.")
            .setCancelable(false)
            .setPositiveButton("Terapkan") { _, _ ->
                if (!ThemeManager.commitPreview()) {
                    Toast.makeText(activity, "Pratinjau sudah berakhir", Toast.LENGTH_SHORT).show()
                }
            }
            .setNeutralButton("Tema lain…") { _, _ ->
                ThemeManager.cancelPreview()
                pickPreview(activity, entries)
            }
            .setNegativeButton("Batal") { _, _ -> ThemeManager.cancelPreview() }
            .show()
    }
}
