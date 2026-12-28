package com.vails.core.update

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import com.vails.core.modules.ModuleStore
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** Unduh APK rilis yang sesuai (Universal atau Core), verifikasi, lalu serahkan ke pemasang Android. */
class UpdateInstallActivity : Activity() {
    private val io = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        val version = intent.getStringExtra(EXTRA_VERSION)
        if (version == null || !version.matches(Regex("[0-9.]+")) || Build.VERSION.SDK_INT < 28) return finish()
        if (!packageManager.canRequestPackageInstalls()) {
            toast("Izinkan Vails memasang aplikasi, lalu tekan Unduh lagi")
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            } catch (e: Exception) {
                toast("Buka pengaturan aplikasi untuk memberi izin")
            }
            return finish()
        }
        toast("Mengunduh v$version…")
        io.execute {
            val file = File(File(cacheDir, "shared").apply { mkdirs() }, "vails-update.apk")
            val error = try {
                download(version, file)
            } catch (e: Exception) {
                "Unduhan gagal: periksa koneksi"
            }
            if (error != null) file.delete()
            runOnUiThread {
                if (error != null) toast(error) else install(file)
                finish()
            }
        }
    }

    private fun variant(): String = try {
        Class.forName("com.vails.features.art.ArtEntry")
        "Vails-Universal.apk"
    } catch (e: ClassNotFoundException) {
        "Vails-Core.apk"
    }

    private fun download(version: String, file: File): String? {
        val con = URL("${UpdateChecker.REPO}/releases/download/v$version/${variant()}").openConnection() as HttpURLConnection
        try {
            con.connectTimeout = 10000
            con.readTimeout = 20000
            if (con.responseCode != 200) return "APK v$version belum ada di rilis (${con.responseCode})"
            con.inputStream.use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_BYTES) return "Berkas terlalu besar"
                        out.write(buf, 0, n)
                    }
                }
            }
        } finally {
            con.disconnect()
        }
        val info = packageManager.getPackageArchiveInfo(file.path, 0) ?: return "Berkas APK rusak"
        if (info.packageName != packageName || info.versionName != version) return "APK tidak sesuai"
        val own = ModuleStore.signers(this, packageName, null)
        if (own.isEmpty() || ModuleStore.signers(this, null, file.path) != own) {
            return "Tanda tangan berbeda (versi debug tidak bisa diperbarui dari rilis)"
        }
        return null
    }

    private fun install(file: File) {
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        try {
            startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
        } catch (e: Exception) {
            toast("Pemasang aplikasi tidak tersedia")
        }
    }

    private fun toast(message: String) = Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()

    companion object {
        const val EXTRA_VERSION = "version"
        private const val MAX_BYTES = 100L * 1024 * 1024
    }
}
