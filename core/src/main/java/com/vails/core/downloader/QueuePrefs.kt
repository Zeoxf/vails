package com.vails.core.downloader

import android.content.Context

/** Pin antrean dan pilihan folder per platform. */
class QueuePrefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("vails_queue", Context.MODE_PRIVATE)

    fun isPinned(id: String): Boolean = sp.getStringSet(PINS, emptySet()).orEmpty().contains(id)

    fun togglePin(id: String) {
        val set = HashSet(sp.getStringSet(PINS, emptySet()).orEmpty())
        if (!set.remove(id)) set.add(id)
        sp.edit().putStringSet(PINS, set).apply()
    }

    var platformFolders: Boolean
        get() = sp.getBoolean(FOLDERS, false)
        set(value) = sp.edit().putBoolean(FOLDERS, value).apply()

    var nameTemplate: String
        get() = sp.getString("name_template", NameTemplate.DEFAULT) ?: NameTemplate.DEFAULT
        set(value) = sp.edit().putString("name_template", value).apply()

    companion object {
        private const val PINS = "pins"
        private const val FOLDERS = "platform_folders"

        /** Nama subfolder dari host; kosong bila platform tidak dikenal. */
        fun platformOf(url: String): String {
            val host = try {
                java.net.URI(url.trim()).host?.lowercase().orEmpty()
            } catch (e: Exception) {
                ""
            }
            fun on(vararg domains: String) = domains.any { host == it || host.endsWith(".$it") }
            return when {
                on("tiktok.com") -> "TikTok"
                on("instagram.com") -> "Instagram"
                on("pinterest.com", "pin.it") -> "Pinterest"
                on("youtube.com", "youtu.be") -> "YouTube"
                on("x.com", "twitter.com") -> "X"
                on("github.com") -> "GitHub"
                else -> ""
            }
        }
    }
}
