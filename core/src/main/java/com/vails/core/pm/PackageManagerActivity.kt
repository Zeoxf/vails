package com.vails.core.pm

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.TextView
import com.vails.core.security.ChecksumMismatchException
import com.vails.core.ui.Ui
import java.util.concurrent.Executors

class PackageManagerActivity : Activity() {

    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var pm: VailsPackageManager
    private lateinit var status: TextView
    private lateinit var list: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Package Manager"
        pm = VailsPackageManager(this)

        val (scroll, root) = Ui.page(this)
        root.addView(Ui.title(this, "Package Manager"))
        status = Ui.body(this, "")
        root.addView(status)
        root.addView(Ui.button(this, "Muat ulang") { refresh() })
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(list)
        setContentView(scroll)

        worker.execute { pm.cleanCache() }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }

    private fun refresh() {
        status.text = "Memuat manifest…"
        worker.execute {
            try {
                val result = pm.loadManifest()
                runOnUiThread { render(result) }
            } catch (e: Exception) {
                runOnUiThread {
                    list.removeAllViews()
                    status.text = "Gagal memuat manifest: ${e.message}"
                }
            }
        }
    }

    private fun render(result: ManifestResult) {
        status.text = "Rilis ${result.manifest.versionName}" + if (result.fromCache) " (cache offline)" else ""
        list.removeAllViews()
        for (p in result.manifest.packages) {
            val st = pm.statusOf(p)
            val installed = pm.installedVersion(p)
            val label = when (st) {
                PackageStatus.NOT_INSTALLED -> "belum terpasang"
                PackageStatus.UPDATE_AVAILABLE -> "pembaruan tersedia (terpasang: $installed)"
                PackageStatus.UP_TO_DATE -> "terbaru"
            }
            list.addView(Ui.body(this, "${p.name}\n${p.type.name} • v${p.versionName} (${p.versionCode}) • $label"))
            if (st != PackageStatus.UP_TO_DATE) {
                val action = if (st == PackageStatus.NOT_INSTALLED) "Pasang" else "Perbarui"
                list.addView(Ui.button(this, "$action ${p.name}") { install(p) })
            }
        }
    }

    private fun install(p: ManifestPackage) {
        if (p.type == PackageType.APK && !packageManager.canRequestPackageInstalls()) {
            status.text = "Izinkan Vails memasang aplikasi, lalu tekan Pasang lagi."
            startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
            )
            return
        }
        status.text = "Mengunduh ${p.name}…"
        worker.execute {
            try {
                val file = pm.downloadVerified(p) { done, total ->
                    val pct = if (total > 0) " ${done * 100 / total}%" else ""
                    runOnUiThread { status.text = "Mengunduh ${p.name}…$pct" }
                }
                when (p.type) {
                    PackageType.ZIP -> {
                        pm.installZip(p, file)
                        runOnUiThread {
                            status.text = "${p.name} terpasang"
                            refresh()
                        }
                    }
                    PackageType.APK -> {
                        val intent = pm.prepareApkInstall(p, file)
                        runOnUiThread {
                            status.text = "Verifikasi SHA-256 lolos. Melanjutkan ke installer sistem…"
                            startActivity(intent)
                        }
                    }
                }
            } catch (e: ChecksumMismatchException) {
                runOnUiThread { status.text = "DITOLAK: ${e.message}" }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Gagal memasang ${p.name}: ${e.message}" }
            }
        }
    }
}
