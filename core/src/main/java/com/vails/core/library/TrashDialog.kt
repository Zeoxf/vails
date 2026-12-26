package com.vails.core.library

import android.app.Activity
import com.vails.core.ui.VailsDialog
import com.vails.core.ui.VailsToast

/** Sampah dari panel Sistem: pulihkan atau hapus permanen. */
object TrashDialog {
    fun open(activity: Activity) {
        val ids = Library.trash.all()
        if (ids.isEmpty()) {
            VailsToast.show(activity, "Sampah kosong")
            return
        }
        val labels: Array<CharSequence> = ids.map { Library.index.resolve(it)?.title ?: it }.toTypedArray()
        VailsDialog.Builder(activity)
            .setTitle("Sampah (${ids.size})")
            .setItems(labels) { _, i -> item(activity, ids[i], labels[i]) }
            .setNegativeButton("Tutup", null)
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
                val uri = Library.index.resolve(id)?.uri
                if (uri != null && !AssetFiles.delete(activity, uri)) {
                    VailsToast.show(activity, "Berkas gagal dihapus")
                } else {
                    Library.index.remove(id)
                    Library.trash.restore(id)
                    VailsToast.show(activity, "Dihapus permanen")
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }
}
