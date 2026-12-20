package com.vails.core.downloader.ui

import java.util.Locale

/** Format teks ringan untuk baris antrean (tanpa dependensi Android supaya bisa diuji di JVM). */
object DownloadFormat {
    fun bytes(n: Long): String {
        if (n < 0) return "?"
        if (n < 1024) return "$n B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var v = n.toDouble()
        var i = -1
        while (v >= 1024 && i < units.lastIndex) {
            v /= 1024
            i++
        }
        return String.format(Locale.US, "%.1f %s", v, units[i])
    }
}
