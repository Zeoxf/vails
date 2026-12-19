package com.vails.core.downloader

import android.content.Context
import com.vails.contract.JsonInstalledRegistry
import com.vails.contract.PackageImporter
import com.vails.contract.TermuxBridgeFactory
import com.vails.contract.VailsFiles
import com.vails.core.downloader.engine.DirectHttpStrategy
import com.vails.core.downloader.engine.DownloadScheduler
import com.vails.core.downloader.engine.JsonQueueStore
import com.vails.core.downloader.engine.ManifestPackageStrategy
import com.vails.core.downloader.engine.QueueStore
import com.vails.core.downloader.engine.StrategyRegistry
import com.vails.core.downloader.engine.TermuxBridgeJobStrategy
import com.vails.core.downloader.exec.AndroidOutputCommitter
import com.vails.core.downloader.exec.ContractPackageInstaller
import com.vails.core.downloader.exec.DownloadFinalizer
import com.vails.core.downloader.exec.HttpTransport
import com.vails.core.downloader.exec.PartStore
import java.io.File

/**
 * Titik rakit (composition root) Downloader: satu instance per proses, dipakai bersama oleh beranda dan
 * DownloaderScreen. UI hanya berbicara dengan [store] (daftar + pendengar) dan [scheduler] (aksi).
 *
 * Catatan: pekerjaan berjalan di thread proses aplikasi (belum ada foreground service). Bila proses dimatikan,
 * item RUNNING dikembalikan ke QUEUED saat engine dibuat lagi dan dilanjutkan dengan Range dari berkas .part.
 */
class DownloadEngine private constructor(context: Context) {
    val store: QueueStore
    val scheduler: DownloadScheduler

    init {
        val app = context.applicationContext
        store = JsonQueueStore(File(app.filesDir, "downloads_queue.json"))

        val parts = PartStore(app.cacheDir)
        parts.purgeOrphans(store.list().filter { it.status.isLive }.map { it.id }.toSet())

        val transport = HttpTransport()
        val bridge = TermuxBridgeFactory.create(app)
        val registry = StrategyRegistry(
            listOf(
                ManifestPackageStrategy(transport),
                TermuxBridgeJobStrategy(bridge = { bridge }),
                DirectHttpStrategy(transport), // cadangan: harus terakhir
            )
        )
        val installer = ContractPackageInstaller(
            PackageImporter(VailsFiles.packsDir(app), JsonInstalledRegistry(File(app.filesDir, "installed_packages.json")))
        )
        val finalizer = DownloadFinalizer(
            committer = AndroidOutputCommitter(app),
            installer = installer,
            zipScratch = File(app.cacheDir, "zipcheck"),
        )
        scheduler = DownloadScheduler(store, registry, finalizer, parts)
        scheduler.start()
    }

    companion object {
        @Volatile
        private var instance: DownloadEngine? = null

        fun get(context: Context): DownloadEngine =
            instance ?: synchronized(this) {
                instance ?: DownloadEngine(context).also { instance = it }
            }
    }
}
