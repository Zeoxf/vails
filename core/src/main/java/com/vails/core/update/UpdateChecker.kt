package com.vails.core.update

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.vails.core.ui.VailsDialog
import com.vails.core.ui.VailsToast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** Pembaruan dari GitHub Releases. Draft tidak terlihat oleh endpoint "latest". */
object UpdateChecker {
    const val REPO = "https://github.com/Zeoxf/vails"
    private const val API = "https://api.github.com/repos/Zeoxf/vails/releases/latest"
    private const val DAY_MS = 24L * 60 * 60 * 1000
    private val io = Executors.newSingleThreadExecutor()

    class Release(val version: String, val notes: String, val url: String)

    private fun prefs(c: Context) = c.getSharedPreferences("vails_update", Context.MODE_PRIVATE)

    /** True bila [latest] lebih baru dari [current]; format angka bertitik, awalan "v" diabaikan. */
    fun isNewer(latest: String, current: String): Boolean {
        fun parts(s: String): List<Int>? {
            val p = s.trim().removePrefix("v").split(".").map { it.toIntOrNull() }
            return if (p.any { it == null }) null else p.filterNotNull()
        }
        val a = parts(latest) ?: return false
        val b = parts(current) ?: return false
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    private fun fetch(): Release? = try {
        val con = URL(API).openConnection() as HttpURLConnection
        try {
            con.connectTimeout = 8000
            con.readTimeout = 8000
            con.setRequestProperty("Accept", "application/vnd.github+json")
            con.setRequestProperty("User-Agent", "Vails")
            if (con.responseCode != 200) null else {
                val o = JSONObject(con.inputStream.bufferedReader().use { it.readText() })
                Release(
                    o.getString("tag_name").removePrefix("v"),
                    if (o.isNull("body")) "" else o.optString("body"),
                    "$REPO/releases/tag/" + o.getString("tag_name"),
                )
            }
        } finally {
            con.disconnect()
        }
    } catch (e: Exception) {
        null
    }

    fun open(activity: Activity, url: String) {
        try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            VailsToast.show(activity, "Tidak ada browser untuk membuka tautan")
        }
    }

    /** Dipanggil saat aplikasi dibuka: diam bila gagal, tiap versi hanya sekali. */
    fun checkOnStart(activity: Activity, current: String) {
        val p = prefs(activity)
        val now = System.currentTimeMillis()
        if (!p.getBoolean("notify", true) || now - p.getLong("checkedAt", 0L) < DAY_MS) return
        io.execute {
            val r = fetch() ?: return@execute
            p.edit().putLong("checkedAt", now).apply()
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                if (isNewer(r.version, current) && p.getString("shown", null) != r.version) {
                    // Dicatat saat tampil, jadi ditutup dengan cara apa pun tidak berulang.
                    p.edit().putString("shown", r.version).apply()
                    show(activity, r, current)
                }
            }
        }
    }

    /** Menu Pembaruan: selalu mengecek dan memberi jawaban. */
    fun openMenu(activity: Activity, current: String) {
        val p = prefs(activity)
        val on = p.getBoolean("notify", true)
        VailsDialog.Builder(activity)
            .setTitle("Pembaruan")
            .setItems(
                arrayOf<CharSequence>("Cek sekarang", if (on) "Matikan pop up pembaruan" else "Nyalakan pop up pembaruan")
            ) { _, which ->
                if (which == 0) {
                    VailsToast.show(activity, "Memeriksa…")
                    io.execute {
                        val r = fetch()
                        activity.runOnUiThread {
                            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                            when {
                                r == null -> VailsToast.show(activity, "Rilis belum tersedia atau GitHub tidak terjangkau")
                                isNewer(r.version, current) -> show(activity, r, current)
                                else -> VailsToast.show(activity, "Sudah versi terbaru ($current)")
                            }
                        }
                    }
                } else {
                    p.edit().putBoolean("notify", !on).apply()
                    VailsToast.show(activity, if (on) "Pop up pembaruan dimatikan" else "Pop up pembaruan dinyalakan")
                }
            }
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun show(activity: Activity, r: Release, current: String) {
        VailsDialog.Builder(activity)
            .setTitle("Pembaruan tersedia")
            .setMessage("Vails v${r.version} (terpasang: v$current)\n\n" + r.notes.take(600))
            .setPositiveButton("Unduh") { _, _ -> open(activity, r.url) }
            .setNegativeButton("Nanti", null)
            .show()
    }
}
