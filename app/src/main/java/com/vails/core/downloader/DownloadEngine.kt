package com.vails.core.downloader

import android.content.Context
import com.vails.core.downloader.exec.SpeedCap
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
import com.vails.core.downloader.provider.ApiResolverChain
import com.vails.core.downloader.registry.EndpointHealthStore
import com.vails.core.downloader.registry.FileRegistryCache
import com.vails.core.downloader.registry.FileUserOverlayStore
import com.vails.core.downloader.registry.RawProviderRegistry
import com.vails.core.downloader.registry.TransportRegistryFetcher
import com.vails.core.downloader.registry.UserRegistryEditor
import com.vails.core.downloader.exec.FallbackLauncher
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
    val policyStore: com.vails.core.downloader.provider.PrefsProviderPolicyStore
    val pickerOffers = PickerOffers(context.applicationContext)
    val netPrefs = NetPrefs(context.applicationContext)
    val startRules = StartRules(context.applicationContext)
    val rawRegistry: RawProviderRegistry
    val registryEditor: UserRegistryEditor
    val health: EndpointHealthStore
    val chain: ApiResolverChain

    init {
        val app = context.applicationContext
        store = JsonQueueStore(File(app.filesDir, "downloads_queue.json"))

        val parts = PartStore(app.cacheDir)
        parts.purgeOrphans(store.list().filter { it.status.isLive }.map { it.id }.toSet())

        val transport = HttpTransport()
        settingsStore = PrefsProviderSettingsStore(app)
        policyStore = com.vails.core.downloader.provider.PrefsProviderPolicyStore(app)
        // Dibuat ulang tiap dipakai agar perubahan folder bridge di Settings langsung berlaku.
        val bridge = { TermuxBridgeFactory.create(app, settingsStore.load().bridgeDir) }
        // Registry Raw: transport sendiri dengan timeout pendek agar sinkron otomatis tidak menahan unduhan saat offline.
        val regDir = File(app.filesDir, "registry")
        val overlayStore = FileUserOverlayStore(File(regDir, "user_overlay.json"))
        registryEditor = UserRegistryEditor(overlayStore)
        health = EndpointHealthStore(File(regDir, "health.json"))
        rawRegistry = RawProviderRegistry(
            fetcher = TransportRegistryFetcher(HttpTransport(connectTimeoutMs = 6_000, readTimeoutMs = 8_000)),
            cache = FileRegistryCache(regDir),
            overlay = overlayStore,
            settings = { settingsStore.load().registrySettings() },
            log = { DiagLog.add("registry", it) },
        )
        chain = ApiResolverChain(transport, rawRegistry, health, settingsStore::load, log = { DiagLog.add("resolve", it) })
        providers = ProviderRegistry(
            listOf(
                GitHubReleaseProvider(transport, abis = android.os.Build.SUPPORTED_ABIS.toList()),                               // halaman repo/rilis GitHub -> aset (+ SHA-256 digest)
                DirectHttpProvider(transport),
                PinterestProvider(transport),                                    // pin tunggal tanpa API pihak ketiga
                chain,                                                            // prioritas 1+2: registry Raw → cache → bawaan, multi-API berurutan (Cobalt/JSON generik/picker)
                TikTokWebProvider(transport),                                    // prioritas 2b: TikTok langsung dari halaman web (tanpa API pihak ketiga)
                TermuxBridgeProvider(
                    bridge = bridge,
                    enabled = { settingsStore.load().bridgeEnabled },
                    unavailableHint = { settingsStore.load().bridgeDir.takeIf { TermuxBridgeFactory.needsAllFilesAccess(app, it) }?.let { "beri izin Akses semua file di Settings → Downloader" } },
                    heartbeatAgeMs = { com.vails.contract.BridgeWatchdog(bridge()).heartbeatAgeMs() },
                ), // prioritas 3: manual, default OFF
            ),
            settingsStore::load,
        )
        val registry = StrategyRegistry(
            listOf(
                ManifestPackageStrategy(transport),
                ProviderStrategy(providers, settingsStore::load, { id, urls -> pickerOffers.put(id, urls) }, { pid -> policyStore.get(pid) }), // cadangan: harus terakhir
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
        SpeedCap.bytesPerSec = netPrefs.capKb * 1024L
        scheduler = DownloadScheduler(
            store, registry, finalizer, parts,
            config = DownloadScheduler.Config(maxConcurrent = NetPrefs.MAX_PARALLEL),
            parallel = { netPrefs.parallel },
            networkAllowed = netPrefs::allowed,
        )
        scheduler.isPinned = QueuePrefs(app)::isPinned
        scheduler.canStart = { startRules.blockReason() == null }
        // Cek tiap menit selama proses hidup, agar antrean mulai saat jadwal terbuka / ruang tersedia.
        val ticker = android.os.Handler(android.os.Looper.getMainLooper())
        ticker.postDelayed(object : Runnable {
            override fun run() {
                scheduler.wake()
                ticker.postDelayed(this, 60_000L)
            }
        }, 60_000L)
        // 1.1.8 part 3: sidecar metadata + Draft Queue Link + log diagnostik. Berjalan di thread pekerja.
        scheduler.addFinishListener { e ->
            DiagLog.downloadFinished(e)
            // Jalur terakhir (opsional, default MATI): serahkan URL media hasil resolve ke Android DownloadManager.
            // ACTION_VIEW sengaja TIDAK otomatis: Android 10+ memblokir activity dari latar belakang → tersedia di menu item.
            if (e.status == DownloadStatus.FAILED && settingsStore.load().autoSystemFallback && !netPrefs.wifiOnly && FallbackLauncher.dmUrl(e) != null) {
                val err = FallbackLauncher.downloadManager(app, e)
                DiagLog.add("dl", "fallback DownloadManager otomatis: ${err ?: "diantrekan"}")
            }
            if (e.status == DownloadStatus.DONE) {
                try {
                    LibraryBridge.onDownloadDone(app, e)
                } catch (ex: Exception) {
                    DiagLog.add("lib", "gagal mencatat aset: ${ex.javaClass.simpleName}: ${ex.message}")
                }
            }
        }
        scheduler.start()
        (app.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager)
            .registerDefaultNetworkCallback(object : android.net.ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: android.net.Network, caps: android.net.NetworkCapabilities) =
                    scheduler.networkChanged()
            })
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
