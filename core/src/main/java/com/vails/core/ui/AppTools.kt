package com.vails.core.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import java.io.File

/** Ukuran teks, cache, dan info perangkat. */
object AppTools {
    private val labels = arrayOf<CharSequence>("Kecil", "Normal", "Besar", "Sangat besar")
    private val scales = floatArrayOf(0.9f, 1f, 1.15f, 1.3f)

    private fun prefs(c: Context) = c.getSharedPreferences("vails_ui", Context.MODE_PRIVATE)

    /** Dipanggil dari attachBaseContext: mengalikan skala sistem dengan pilihan pengguna. */
    fun scaled(base: Context): Context {
        val f = prefs(base).getFloat("textScale", 1f)
        if (f == 1f) return base
        val c = Configuration(base.resources.configuration)
        c.fontScale *= f
        return base.createConfigurationContext(c)
    }

    private fun files(dir: File) = dir.walkBottomUp().filter { it.isFile }

    fun openMenu(activity: Activity) {
        val size = files(activity.cacheDir).sumOf { it.length() } / (1024f * 1024f)
        VailsDialog.Builder(activity)
            .setTitle("Tampilan & penyimpanan")
            .setItems(arrayOf<CharSequence>("Ukuran teks", "Bersihkan cache (%.1f MB)".format(size), "Cadangkan pengaturan", "Pulihkan pengaturan", "Cadangkan proyek", "Pulihkan proyek")) { _, which ->
                when (which) {
                    0 -> textSize(activity)
                    1 -> clearCache(activity)
                    else -> activity.startActivity(
                        android.content.Intent(activity, BackupActivity::class.java).putExtra(BackupActivity.EXTRA_RESTORE, which == 3 || which == 5)
                            .putExtra(BackupActivity.EXTRA_PROJECTS, which >= 4)
                    )
                }
            }
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun textSize(activity: Activity) {
        val now = prefs(activity).getFloat("textScale", 1f)
        val selected = scales.indexOfFirst { it == now }.coerceAtLeast(0)
        VailsDialog.Builder(activity)
            .setTitle("Ukuran teks")
            .setSingleChoiceItems(labels, selected) { d, i ->
                prefs(activity).edit().putFloat("textScale", scales[i]).apply()
                d.dismiss()
                activity.recreate()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    /** Berkas di bawah 1 jam dibiarkan karena bisa masih dipakai proses yang berjalan. */
    private fun clearCache(activity: Activity) {
        val limit = System.currentTimeMillis() - 60 * 60 * 1000
        val n = files(activity.cacheDir).filter { it.lastModified() < limit }.toList().count { it.delete() }
        VailsToast.show(activity, "$n berkas cache dihapus")
    }

    fun copyDeviceInfo(activity: Activity, version: String) {
        val text = "Vails $version\nPerangkat: ${Build.MANUFACTURER} ${Build.MODEL}\n" +
            "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\nABI: ${Build.SUPPORTED_ABIS.joinToString()}"
        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Info perangkat", text))
        VailsToast.show(activity, "Info perangkat disalin")
    }
}
