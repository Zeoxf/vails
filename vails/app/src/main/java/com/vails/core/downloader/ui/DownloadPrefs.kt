package com.vails.core.downloader.ui

import android.content.Context

/** Preferensi UI Downloader (tersimpan lokal; tidak memengaruhi engine). */
class DownloadPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("vails_downloader", Context.MODE_PRIVATE)

    /** Buka hasil di Viewer (lewat ModuleRouter) otomatis begitu unduhan selesai. */
    var autoOpen: Boolean
        get() = prefs.getBoolean(KEY_AUTO_OPEN, false)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_OPEN, value).apply()

    private companion object {
        const val KEY_AUTO_OPEN = "auto_open"
    }
}
