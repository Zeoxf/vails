package com.vails.core.modules

import android.app.Activity
import android.content.Intent
import com.vails.core.ui.VailsDialog
import com.vails.core.ui.VailsToast
import com.vails.core.update.UpdateChecker
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Detail modul di Pusat Modul: ukuran, ruang kosong, kecocokan, dan tindakan. */
object ModuleDetail {
    fun open(activity: Activity, m: ModuleStore.Module) {
        VailsToast.show(activity, "Memuat info…")
        val version = activity.packageManager.getPackageInfo(activity.packageName, 0).versionName.orEmpty()
        Thread {
            val remote = remoteSize(version, m.asset)
            activity.runOnUiThread { if (!activity.isFinishing && !activity.isDestroyed) show(activity, m, version, remote) }
        }.start()
    }

    private fun remoteSize(version: String, asset: String): Long = try {
        val con = URL("https://api.github.com/repos/Zeoxf/vails/releases/tags/v$version").openConnection() as HttpURLConnection
        con.connectTimeout = 8000
        con.readTimeout = 8000
        con.setRequestProperty("User-Agent", "Vails")
        try {
            val list = JSONObject(con.inputStream.bufferedReader().use { it.readText() }).getJSONArray("assets")
            (0 until list.length()).map { list.getJSONObject(it) }.firstOrNull { it.getString("name") == asset }?.getLong("size") ?: 0L
        } finally {
            con.disconnect()
        }
    } catch (e: Exception) {
        0L
    }

    private fun mb(bytes: Long) = "%.1f MB".format(bytes / (1024f * 1024f))

    private fun show(activity: Activity, m: ModuleStore.Module, version: String, remote: Long) {
        val name = m.id.replaceFirstChar { it.uppercase() }
        val builtIn = try {
            Class.forName("${m.prefix}${name}Entry"); true
        } catch (e: ClassNotFoundException) {
            false
        }
        val installed = ModuleStore.isInstalled(activity, m)
        val status = when {
            builtIn -> "Bawaan aplikasi"
            !installed -> "Belum terpasang"
            ModuleStore.loader(activity, m) != null -> "Terpasang"
            else -> "Tidak cocok, unduh ulang"
        }
        val file = java.io.File(java.io.File(activity.filesDir, "modules"), "${m.id}.apk")
        val info = "Status: $status\nVersi yang cocok: $version\n" +
            (if (installed) "Ukuran terpasang: ${mb(file.length())}\n" else "") +
            (if (remote > 0) "Ukuran unduhan: ${mb(remote)}\n" else "Ukuran unduhan: tidak tersedia\n") +
            "Ruang kosong: ${mb(activity.filesDir.usableSpace)}"
        val dialog = VailsDialog.Builder(activity).setTitle(m.title).setMessage(info)
        fun install(fromFile: Boolean) = activity.startActivity(
            Intent(activity, ModuleInstallActivity::class.java)
                .putExtra(ModuleInstallActivity.EXTRA_FILE, fromFile)
                .putExtra(ModuleInstallActivity.EXTRA_MODULE, m.id)
        )
        if (builtIn) {
            dialog.setPositiveButton("Versi lain") { _, _ -> UpdateChecker.openMenu(activity, version) }
        } else {
            dialog.setPositiveButton(if (installed) "Unduh ulang" else "Unduh") { _, _ -> install(false) }
            if (installed) {
                dialog.setNeutralButton("Hapus") { _, _ -> ModuleStore.remove(activity, m); ModuleStore.restart(activity) }
            } else {
                dialog.setNeutralButton("Dari berkas") { _, _ -> install(true) }
            }
        }
        dialog.setNegativeButton("Tutup", null).show()
    }
}
