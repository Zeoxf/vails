package com.vails.core.downloader

import android.content.Context
import com.vails.contract.JsonInstalledRegistry
import com.vails.contract.PackageImporter
import com.vails.contract.TermuxBridgeFactory
import com.vails.contract.VailsFiles
import com.vails.core.diag.DiagLog
import com.vails.core.downloader.engine.DownloadScheduler
import com.vails.core.downloader.engine.JsonQueueStore
import com.vails.core.downloader.engine.ManifestPackageStrategy
import com.vails.core.downloader.engine.QueueStore
import com.vails.core.downloader.engine.StrategyRegistry
import com.vails.core.downloader.engine.ProviderStrategy
import com.vails.core.downloader.exec.AndroidOutputCommitter
import com.vails.core.downloader.exec.ContractPackageInstaller
import com.vails.core.downloader.exec.DownloadFinalizer
import com.vails.core.downloader.exec.HttpTransport
import com.vails.core.downloader.exec.PartStore
import com.vails.core.downloader.provider.BackupEndpointProvider
import com.vails.core.downloader.provider.ConfigurableApiProvider
import com.vails.core.downloader.provider.DirectHttpProvider
import com.vails.core.downloader.provider.GitHubReleaseProvider
import com.vails.core.downloader.provider.PinterestProvider
import com.vails.core.downloader.provider.PrefsProviderSettingsStore
import com.vails.core.downloader.provider.ProviderRegistry
import com.vails.core.downloader.provider.TermuxBridgeProvider
import com.vails.core.downloader.provider.TikTokWebProvider
import com.vails.core.library.LibraryBridge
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
    val providers: ProviderRegistry
    val settingsStore: PrefsProviderSettingsStore

    init {
        val app = context.applicationContext
        store = JsonQueueStore(File(app.filesDir, "downloads_queue.json"))

        val parts = PartStore(app.cacheDir)
        parts.purgeOrphans(store.list().filter { it.status.isLive }.map { it.id }.toSet())

        val transport = HttpTransport()
        settingsStore = PrefsProviderSettingsStore(app)
        // Dibuat ulang tiap dipakai agar perubahan folder bridge di Settings langsung berlaku.
        val bridge = { TermuxBridgeFactory.create(app, settingsStore.load().bridgeDir) }
        providers = ProviderRegistry(
            listOf(
                GitHubReleaseProvider(transport, abis = android.os.Build.SUPPORTED_ABIS.toList()),                               // halaman repo/rilis GitHub -> aset (+ SHA-256 digest)
                DirectHttpProvider(transport),
                PinterestProvider(transport),                                    // pin tunggal tanpa API pihak ketiga
                ConfigurableApiProvider(transport, settingsStore::load),          // prioritas 1: Cobalt-style utama
                BackupEndpointProvider(transport, settingsStore::load),          // prioritas 2: endpoint cadangan berurutan
                TikTokWebProvider(transport),                                    // prioritas 2b: TikTok langsung dari halaman web (tanpa API pihak ketiga)
                TermuxBridgeProvider(
                    bridge = bridge,
                    enabled = { settingsStore.load().bridgeEnabled },
                    unavailableHint = { settingsStore.load().bridgeDir.takeIf { TermuxBridgeFactory.needsAllFilesAccess(app, it) }?.let { "beri izin Akses semua file di Settings → Downloader" } },
                ), // prioritas 3: manual, default OFF
            ),
            settingsStore::load,
        )
        val registry = StrategyRegistry(
            listOf(
                ManifestPackageStrategy(transport),
                ProviderStrategy(providers, settingsStore::load), // cadangan: harus terakhir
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
        // 1.1.8 part 3: sidecar metadata + Draft Queue Link + log diagnostik. Berjalan di thread pekerja.
        scheduler.addFinishListener { e ->
            DiagLog.downloadFinished(e)
            if (e.status == DownloadStatus.DONE) {
                try {
                    LibraryBridge.onDownloadDone(app, e)
                } catch (ex: Exception) {
                    DiagLog.add("lib", "gagal mencatat aset: ${ex.javaClass.simpleName}: ${ex.message}")
                }
            }
        }
        scheduler.start()
        DownloadService.attach(app, store) // foreground service + notifikasi selama ada unduhan aktif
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
