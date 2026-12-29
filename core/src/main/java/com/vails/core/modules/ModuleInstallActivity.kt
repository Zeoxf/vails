package com.vails.core.modules

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** Pasang modul Art dari rilis GitHub versi yang sama, atau dari berkas. */
class ModuleInstallActivity : Activity() {
    private val io = Executors.newSingleThreadExecutor()
    private val module by lazy {
        ModuleStore.Module.values().firstOrNull { it.id == intent.getStringExtra(EXTRA_MODULE) } ?: ModuleStore.Module.ART
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        if (intent.getBooleanExtra(EXTRA_FILE, false)) {
            val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            try {
                startActivityForResult(pick, 1)
            } catch (e: Exception) {
                done("Pemilih berkas tidak tersedia")
            }
        } else {
            download()
        }
    }

    private fun download() {
        toast("Mengunduh ${module.title}…")
        val version = packageManager.getPackageInfo(packageName, 0).versionName
        io.execute {
            val error = try {
                val con = URL("https://github.com/Zeoxf/vails/releases/download/v$version/${module.asset}")
                    .openConnection() as HttpURLConnection
                con.connectTimeout = 10000
                con.readTimeout = 20000
                try {
                    if (con.responseCode != 200) "Modul v$version belum ada di rilis (${con.responseCode})"
                    else if (con.contentLengthLong * 2 > filesDir.usableSpace) "Ruang penyimpanan tidak cukup"
                    else con.inputStream.use { ModuleStore.install(applicationContext, module, it) }
                } finally {
                    con.disconnect()
                }
            } catch (e: Exception) {
                "Unduhan gagal: periksa koneksi"
            }
            runOnUiThread { finishInstall(error) }
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return finish()
        io.execute {
            val error = try {
                contentResolver.openInputStream(uri)!!.use { ModuleStore.install(applicationContext, module, it) }
            } catch (e: Exception) {
                "Berkas tidak bisa dibaca"
            }
            runOnUiThread { finishInstall(error) }
        }
    }

    private fun finishInstall(error: String?) {
        if (error != null) return done(error)
        toast("${module.title} terpasang")
        ModuleStore.restart(this)
    }

    private fun toast(message: String) = Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()

    private fun done(message: String) {
        toast(message)
        finish()
    }

    companion object {
        const val EXTRA_FILE = "file"
        const val EXTRA_MODULE = "module"
    }
}
