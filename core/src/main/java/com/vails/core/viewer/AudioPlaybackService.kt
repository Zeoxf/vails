package com.vails.core.viewer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import com.vails.core.R
import com.vails.core.ui.Redaction

/** Jembatan sempit antara ViewerHost (pemilik pemutar) dan layanan latar. Semua dipanggil dari main thread. */
object BackgroundBridge {
    interface Controller {
        /** Hanya aset audio yang boleh dilanjutkan di latar. */
        val eligible: Boolean
        val title: String
        val isPlaying: Boolean
        val positionMs: Long
        val durationMs: Long
        fun play()
        fun pause()
        fun seekTo(ms: Long)
    }

    @Volatile var controller: Controller? = null
    @Volatile var listener: (() -> Unit)? = null

    fun notifyState() { listener?.invoke() }
}

/**
 * Putar audio di latar + MediaSession (kontrol layar kunci/notifikasi). Pemutar tetap milik ViewerHost
 * (MediaPlayer di Activity); layanan hanya menjaga proses hidup dan menampilkan kontrol.
 * Batasan: bila Activity dihancurkan sistem, pemutaran berhenti dan layanan menutup diri.
 */
class AudioPlaybackService : Service() {
    private var session: MediaSession? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Putar audio Vails", NotificationManager.IMPORTANCE_LOW))
        }
        session = MediaSession(this, "VailsAudio").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { BackgroundBridge.controller?.play() }
                override fun onPause() { BackgroundBridge.controller?.pause() }
                override fun onSeekTo(pos: Long) { BackgroundBridge.controller?.seekTo(pos) }
                override fun onStop() { BackgroundBridge.controller?.pause(); stopSelf() }
            })
            isActive = true
        }
        BackgroundBridge.listener = { refresh() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY -> BackgroundBridge.controller?.play()
            ACTION_PAUSE -> BackgroundBridge.controller?.pause()
            ACTION_STOP -> { BackgroundBridge.controller?.pause(); stopSelf(); return START_NOT_STICKY }
        }
        refresh()
        return START_NOT_STICKY
    }

    private fun refresh() {
        val c = BackgroundBridge.controller
        if (c == null || !c.eligible) {
            // Dimulai lewat startForegroundService: berhenti tanpa startForeground membuat proses crash.
            val placeholder = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else Notification.Builder(this))
                .setSmallIcon(R.drawable.ic_viewer).setContentTitle("Vails").build()
            show(placeholder)
            stopForeground(true)
            stopSelf()
            return
        }
        val playing = c.isPlaying
        // Redaksi aktif: judul tidak boleh bocor ke notifikasi / layar kunci.
        val title = if (Redaction.active(this)) "Media Vails" else c.title
        session?.setPlaybackState(
            PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP or PlaybackState.ACTION_SEEK_TO)
                .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, c.positionMs, if (playing) 1f else 0f)
                .build()
        )
        session?.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, c.durationMs)
                .build()
        )
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else Notification.Builder(this)
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        b.setSmallIcon(R.drawable.ic_viewer)
            .setContentTitle(title)
            .setContentText("Vails")
            .setOngoing(playing)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .addAction(action(if (playing) R.drawable.ic_pause else R.drawable.ic_play, if (playing) "Jeda" else "Putar", if (playing) ACTION_PAUSE else ACTION_PLAY))
            .addAction(action(R.drawable.ic_close, "Tutup", ACTION_STOP))
            .setStyle(Notification.MediaStyle().setMediaSession(session?.sessionToken).setShowActionsInCompactView(0, 1))
        open?.let { b.setContentIntent(it) }
        val n = b.build()
        show(n)
    }

    private fun show(n: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            else startForeground(NOTIF_ID, n)
        } catch (e: Exception) {
            com.vails.contract.Failures.report("viewer", "layanan audio", e)
            stopSelf()
        }
    }

    private fun action(icon: Int, label: String, act: String): Notification.Action {
        val pi = PendingIntent.getService(
            this, act.hashCode(), Intent(this, AudioPlaybackService::class.java).setAction(act),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Action.Builder(Icon.createWithResource(this, icon), label, pi).build()
    }

    override fun onDestroy() {
        BackgroundBridge.listener = null
        session?.release()
        session = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "vails_audio"
        private const val NOTIF_ID = 4201
        private const val ACTION_PLAY = "com.vails.core.audio.PLAY"
        private const val ACTION_PAUSE = "com.vails.core.audio.PAUSE"
        private const val ACTION_STOP = "com.vails.core.audio.STOP"

        /** Dipanggil saat audio mulai diputar dengan Activity masih tampil (aman dari batasan FGS latar belakang). */
        fun start(context: Context) {
            val i = Intent(context, AudioPlaybackService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i) else context.startService(i)
            } catch (e: Exception) {
                com.vails.core.diag.DiagLog.add("audio", "layanan latar gagal: ${e.javaClass.simpleName}")
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, AudioPlaybackService::class.java))
        }
    }
}
