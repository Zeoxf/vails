package com.vails.core.downloader

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.vails.core.MainActivity
import com.vails.core.recovery.Recovery
import com.vails.core.downloader.engine.QueueStore

/**
 * Foreground service (tipe dataSync) agar unduhan tetap jalan saat aplikasi ditutup/ke latar, dengan notifikasi progres.
 * Hidup hanya selama ada item QUEUED/RESOLVING/RUNNING/VERIFYING; berhenti sendiri begitu antrean tidak aktif
 * (item PAUSED tidak menahan service). Tidak ada logika unduh di sini: hanya mengamati [QueueStore].
 */
class DownloadService : Service() {

    private val main = Handler(Looper.getMainLooper())
    private var unlisten: (() -> Unit)? = null
    private var lastNotifyAt = 0L
    private var store: QueueStore? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Recovery.guard("downloader", "layanan unduhan") {
            ensureChannel(this)
            if (!Recovery.blocked("downloader")) store = DownloadEngine.get(this).store.also { s ->
                unlisten = s.addListener { entries -> onEntries(entries) }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val entries = store?.list().orEmpty()
        // startForeground wajib dipanggil walau engine gagal; bila sistem menolak, berhenti saja.
        val shown = Recovery.guard("downloader", "notifikasi unduhan") { startFg(buildNotification(entries)) }
        if (!shown || !isActive(entries)) stopSelfSoon()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        unlisten?.invoke()
        unlisten = null
        super.onDestroy()
    }

    private fun onEntries(entries: List<DownloadEntry>) {
        if (!isActive(entries)) {
            stopSelfSoon()
            return
        }
        val now = System.currentTimeMillis()
        if (now - lastNotifyAt < NOTIFY_INTERVAL_MS) return // progres datang sangat sering
        lastNotifyAt = now
        runCatching { manager(this).notify(NOTIF_ID, buildNotification(entries)) }
    }

    private fun stopSelfSoon() {
        main.post {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun startFg(n: Notification) {
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        ServiceCompat.startForeground(this, NOTIF_ID, n, type)
    }

    private fun buildNotification(entries: List<DownloadEntry>): Notification {
        val active = entries.filter { it.status in ACTIVE }
        val current = active.firstOrNull { it.status == DownloadStatus.RUNNING }
            ?: active.firstOrNull { it.status == DownloadStatus.RESOLVING || it.status == DownloadStatus.VERIFYING }
            ?: active.firstOrNull()
        val title = when (active.size) {
            0 -> "Vails Downloader"
            1 -> "Mengunduh 1 berkas"
            else -> "Mengunduh ${active.size} berkas"
        }
        val text = current?.let { "${current.status.label}: ${current.outputName ?: current.fileName}" } ?: "Selesai"
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL_ID) else legacyBuilder()
        b.setSmallIcon(com.vails.core.R.drawable.ic_download)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        val pct = current?.takeIf { it.status == DownloadStatus.RUNNING }?.progressPercent ?: -1
        if (current != null && current.status == DownloadStatus.RUNNING && pct >= 0) b.setProgress(100, pct, false)
        else if (current != null) b.setProgress(0, 0, true)
        return b.build()
    }

    @Suppress("DEPRECATION")
    private fun legacyBuilder(): Notification.Builder = Notification.Builder(this)

    companion object {
        private const val CHANNEL_ID = "vails_downloads"
        private const val NOTIF_ID = 4401
        private const val NOTIFY_INTERVAL_MS = 1_000L
        private val ACTIVE = setOf(DownloadStatus.QUEUED, DownloadStatus.RESOLVING, DownloadStatus.RUNNING, DownloadStatus.VERIFYING)

        fun isActive(entries: List<DownloadEntry>): Boolean = entries.any { it.status in ACTIVE }

        private fun manager(c: Context) = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        private fun ensureChannel(c: Context) {
            if (Build.VERSION.SDK_INT < 26) return
            manager(c).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Unduhan", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Progres unduhan Vails"
                    setShowBadge(false)
                }
            )
        }

        /**
         * Pasang pengamat antrean: bila ada item aktif, nyalakan service. Aman dipanggil sekali dari [DownloadEngine].
         * Android 12+ melarang start FGS dari latar; kegagalan ditelan (unduhan tetap jalan selama proses hidup).
         */
        fun attach(context: Context, store: QueueStore) {
            val app = context.applicationContext
            var wasActive = false
            store.addListener { entries ->
                val active = isActive(entries)
                if (active && !wasActive) start(app)
                wasActive = active
            }
            if (isActive(store.list())) { wasActive = true; start(app) }
        }

        private fun start(app: Context) {
            try {
                ContextCompat.startForegroundService(app, Intent(app, DownloadService::class.java))
            } catch (e: Exception) {
                // ForegroundServiceStartNotAllowedException / SecurityException: abaikan.
            }
        }
    }
}
