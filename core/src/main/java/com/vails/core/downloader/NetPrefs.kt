package com.vails.core.downloader

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.vails.core.downloader.exec.SpeedCap

/** Aturan jaringan antrean: Wi-Fi saja, jumlah paralel, batas kecepatan. */
class NetPrefs(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("vails_net", Context.MODE_PRIVATE)

    var wifiOnly: Boolean
        get() = prefs.getBoolean("wifi_only", false)
        set(v) = prefs.edit().putBoolean("wifi_only", v).apply()

    var parallel: Int
        get() = prefs.getInt("parallel", 2).coerceIn(1, MAX_PARALLEL)
        set(v) = prefs.edit().putInt("parallel", v).apply()

    /** KB per detik untuk semua unduhan internal; 0 = tanpa batas. */
    var capKb: Int
        get() = prefs.getInt("cap_kb", 0)
        set(v) {
            prefs.edit().putInt("cap_kb", v).apply()
            SpeedCap.bytesPerSec = v * 1024L
        }

    fun allowed(): Boolean {
        if (!wifiOnly) return true
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    companion object {
        const val MAX_PARALLEL = 4
    }
}
