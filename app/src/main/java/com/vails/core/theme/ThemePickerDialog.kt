package com.vails.core.theme

import android.app.Activity
import com.vails.core.ui.VailsDialog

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

        val dialog = VailsDialog.Builder(activity)
            .setTitle("Theme Pack")
            .setSingleChoiceItems(labels, checked) { d, which ->
                val e = entries[which]
                if (!ThemeManager.select(e.spec.id)) {
                    com.vails.core.ui.VailsToast.show(activity, "Tema tidak ditemukan")
                } else if (ThemeManager.followSystem) {
                    val slot = if (e.spec.dark) "gelap" else "terang"
                    val now = if (ThemeManager.isSystemNight) "gelap" else "terang"
                    com.vails.core.ui.VailsToast.show(activity, "Disimpan untuk mode $slot" + if (slot != now) " (HP sedang mode $now)" else "")
                }
                d.dismiss()
            }
            .setNeutralButton("Impor…") { _, _ -> onImport() }
            .setPositiveButton("Pratinjau…") { _, _ -> pickPreview(activity, entries) }
            .setNegativeButton("Aksen modul…") { _, _ -> ModuleAccentDialog.show(activity) }
            .create()
        dialog.show()

        dialog.onItemLongClick = { pos ->
            val e = entries[pos]
            when {
                e.builtin -> com.vails.core.ui.VailsToast.show(activity, "Tema bawaan tidak bisa dihapus")
                else -> confirmDelete(activity, e, dialog)
            }
        }
    }

    private fun confirmDelete(activity: Activity, e: ThemeEntry, parent: VailsDialog) {
        VailsDialog.Builder(activity)
            .setTitle("Hapus tema?")
            .setMessage("\"${e.spec.name}\" akan dihapus dari perangkat.")
            .setPositiveButton("Hapus") { _, _ ->
                if (ThemeManager.registry.delete(e.spec.id)) {
                    ThemeManager.reload()
                    parent.dismiss()
                    com.vails.core.ui.VailsToast.show(activity, "Tema dihapus")
                } else {
                    com.vails.core.ui.VailsToast.show(activity, "Gagal menghapus tema")
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    // ---- Hot-Preview (1.1.8): lihat dulu, baru terapkan --------------------------------------

    private fun pickPreview(activity: Activity, entries: List<ThemeEntry>) {
        VailsDialog.Builder(activity)
            .setTitle("Pratinjau tema")
            .setItems(entries.map { it.spec.name }.toTypedArray()) { _, which ->
                val e = entries[which]
                if (!ThemeManager.startPreview(e.spec.id)) {
                    com.vails.core.ui.VailsToast.show(activity, "Tema tidak ditemukan")
                } else {
                    confirmPreview(activity, entries, e)
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    /** Layar sudah memakai tema pratinjau; pilihan tersimpan baru berubah bila "Terapkan". */
    private fun confirmPreview(activity: Activity, entries: List<ThemeEntry>, e: ThemeEntry) {
        VailsDialog.Builder(activity)
            .setTitle("Pratinjau: " + e.spec.name)
            .setMessage("Tema ini hanya sementara sampai kamu menerapkannya.")
            .setCancelable(false)
            .setPositiveButton("Terapkan") { _, _ ->
                if (!ThemeManager.commitPreview()) {
                    com.vails.core.ui.VailsToast.show(activity, "Pratinjau sudah berakhir")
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
