package com.vails.core.downloader

import android.content.Context
import java.util.Calendar

/** Kapan unduhan BARU boleh dimulai (jam dan ruang kosong). Unduhan yang sedang jalan tidak diputus. */
class StartRules(context: Context) {
    private val app = context.applicationContext
    private val sp = app.getSharedPreferences("vails_start", Context.MODE_PRIVATE)

    /** "22-6" = pukul 22:00 sampai 06:00; kosong = kapan saja. */
    var window: String
        get() = sp.getString("window", "").orEmpty()
        set(value) = sp.edit().putString("window", value).apply()

    /** 0 = tanpa batas. */
    var minFreeMb: Int
        get() = sp.getInt("min_free_mb", 500)
        set(value) = sp.edit().putInt("min_free_mb", value).apply()

    /** null = boleh mulai; selain itu alasan menunggu. */
    fun blockReason(): String? {
        parseWindow(window)?.let { (from, to) ->
            val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            val inside = if (from < to) hour >= from && hour < to else hour >= from || hour < to
            if (!inside) return "menunggu jadwal $from:00–$to:00"
        }
        if (minFreeMb > 0 && app.cacheDir.usableSpace < minFreeMb * 1024L * 1024L) {
            return "ruang kosong di bawah $minFreeMb MB"
        }
        return null
    }

    companion object {
        fun parseWindow(value: String): Pair<Int, Int>? {
            val parts = value.split("-").map { it.trim().toIntOrNull() ?: return null }
            if (parts.size != 2 || parts[0] !in 0..23 || parts[1] !in 0..23 || parts[0] == parts[1]) return null
            return parts[0] to parts[1]
        }
    }
}
