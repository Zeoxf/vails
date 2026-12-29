package com.vails.core.library

import android.app.Activity
import android.content.Context
import com.vails.core.ui.VailsDialog
import com.vails.core.ui.VailsToast

/** Sampah: pulihkan, hapus permanen, kosongkan, dan hapus otomatis 30 hari (mati secara bawaan). */
object TrashDialog {
    private const val KEEP_MS = 30L * 24 * 60 * 60 * 1000
    private const val AUTO = "auto"

    private fun prefs(c: Context) = c.getSharedPreferences("vails_trash", Context.MODE_PRIVATE)

    /** Dipasang sekali: mencatat kapan tiap item masuk Sampah. */
    fun track(c: Context) {
        val p = prefs(c)
        Library.trash.listener = { id, added ->
            if (added) p.edit().putLong("at:$id", System.currentTimeMillis()).apply()
            else p.edit().remove("at:$id").apply()
        }
    }

    /** Hanya bila diaktifkan. Item tanpa catatan waktu mulai dihitung dari sekarang. */
    fun purgeExpired(c: Context) {
        val p = prefs(c)
        if (!p.getBoolean(AUTO, false)) return
        val now = System.currentTimeMillis()
        for (id in Library.trash.all()) {
            val at = p.getLong("at:$id", 0L)
            if (at == 0L) p.edit().putLong("at:$id", now).apply()
            else if (now - at >= KEEP_MS) deleteForever(c, id)
        }
    }

    private fun deleteForever(c: Context, id: String): Boolean {
        val uri = Library.index.resolve(id)?.uri
        if (uri != null && !AssetFiles.delete(c, uri)) return false
        Library.index.remove(id)
        Library.trash.restore(id)
        return true
    }

    fun open(activity: Activity) {
        val ids = Library.trash.all()
        val auto = prefs(activity).getBoolean(AUTO, false)
        val names = ids.map { Library.index.resolve(it)?.title ?: it }
        val labels: Array<CharSequence> =
            (listOf("Hapus otomatis 30 hari: " + if (auto) "Nyala" else "Mati", "Kosongkan sampah") + names).toTypedArray()
        VailsDialog.Builder(activity)
            .setTitle("Sampah (${ids.size})")
            .setItems(labels) { _, i ->
                when (i) {
                    0 -> toggle(activity, auto)
                    1 -> empty(activity)
                    else -> item(activity, ids[i - 2], names[i - 2])
                }
            }
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun toggle(activity: Activity, on: Boolean) {
        if (on) {
            prefs(activity).edit().putBoolean(AUTO, false).apply()
            VailsToast.show(activity, "Hapus otomatis dimatikan")
            return
        }
        VailsDialog.Builder(activity)
            .setTitle("Hapus otomatis 30 hari?")
            .setMessage("Item yang 30 hari di Sampah akan dihapus permanen saat Vails dibuka.")
            .setPositiveButton("Nyalakan") { _, _ ->
                prefs(activity).edit().putBoolean(AUTO, true).apply()
                purgeExpired(activity)
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun empty(activity: Activity) {
        val ids = Library.trash.all()
        if (ids.isEmpty()) {
            VailsToast.show(activity, "Sampah kosong")
            return
        }
        VailsDialog.Builder(activity)
            .setTitle("Hapus permanen ${ids.size} item?")
            .setMessage("Tidak bisa diurungkan.")
            .setPositiveButton("Hapus semua") { _, _ ->
                val failed = ids.count { !deleteForever(activity, it) }
                VailsToast.show(activity, if (failed == 0) "Sampah dikosongkan" else "$failed item gagal dihapus")
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun item(activity: Activity, id: String, title: CharSequence) {
        VailsDialog.Builder(activity)
            .setTitle(title)
            .setMessage("Hapus permanen tidak bisa diurungkan.")
            .setPositiveButton("Pulihkan") { _, _ ->
                Library.trash.restore(id)
                VailsToast.show(activity, "Dipulihkan")
            }
            .setNeutralButton("Hapus permanen") { _, _ ->
                VailsToast.show(activity, if (deleteForever(activity, id)) "Dihapus permanen" else "Berkas gagal dihapus")
            }
            .setNegativeButton("Batal", null)
            .show()
    }
}
