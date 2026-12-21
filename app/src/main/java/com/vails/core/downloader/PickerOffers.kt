package com.vails.core.downloader

import android.content.Context

/** Item tambahan yang menunggu dipilih pengguna, per id entri antrean. */
class PickerOffers(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("vails_picker", Context.MODE_PRIVATE)

    fun put(id: String, urls: List<String>) = prefs.edit().putString(id, urls.joinToString("\n")).apply()

    fun get(id: String): List<String> = prefs.getString(id, null)?.split("\n")?.filter { it.isNotEmpty() }.orEmpty()

    fun clear(id: String) = prefs.edit().remove(id).apply()
}
