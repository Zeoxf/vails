package com.vails.core.ui

import android.app.Activity

/** Peringatan satu tombol di atas VailsDialog. */
class VailsAlertSheet(private val activity: Activity, private val title: String, private val message: String) {
    fun show() {
        if (activity.isFinishing || activity.isDestroyed) return
        VailsDialog.Builder(activity).setTitle("⛔ $title").setMessage(message).setPositiveButton("Mengerti", null).show()
    }
}
