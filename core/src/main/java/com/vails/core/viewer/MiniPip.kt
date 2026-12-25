package com.vails.core.viewer

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import com.vails.core.ui.Ui
import kotlin.math.abs

/** Mini PiP di dalam aplikasi: video tetap jalan di atas layar lain. Hanya gambar, tanpa judul/URL. */
object MiniPip : Application.ActivityLifecycleCallbacks {
    private var app: Application? = null
    private var player: MediaPlayer? = null
    private var uri: Uri? = null
    private var view: View? = null
    private var ready = false
    private var wantPlay = true
    private var posX = -1f
    private var posY = -1f

    fun start(activity: Activity, source: Uri, positionMs: Int): Boolean {
        close()
        val mp = MediaPlayer()
        try {
            mp.setDataSource(activity.applicationContext, source)
            mp.setOnPreparedListener {
                ready = true
                it.seekTo(positionMs)
                if (wantPlay) it.start()
                // Pasang ulang agar ukuran sesuai rasio yang baru diketahui.
                (view?.context as? Activity)?.let(::attach)
            }
            mp.setOnCompletionListener {
                wantPlay = false
                (view?.context as? Activity)?.let(::attach)
            }
            mp.setOnErrorListener { _, _, _ -> close(); true }
            mp.prepareAsync()
        } catch (e: Exception) {
            mp.release()
            return false
        }
        player = mp
        uri = source
        wantPlay = true
        app = activity.application.also { it.registerActivityLifecycleCallbacks(this) }
        return true
    }

    fun close() {
        detach()
        app?.unregisterActivityLifecycleCallbacks(this)
        app = null
        ready = false
        player?.release()
        player = null
    }

    private fun MediaPlayer.videoWidthSafe() = if (ready && videoHeight > 0) videoWidth else 0

    private fun detach() {
        view?.let { (it.parent as? ViewGroup)?.removeView(it) }
        view = null
    }

    private fun expand(activity: Activity) {
        val source = uri ?: return
        val at = if (ready) player?.currentPosition?.toLong() ?: 0L else 0L
        close()
        activity.startActivity(
            Intent(activity, ViewerHost::class.java)
                .setData(source)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .putExtra(ViewerEntry.EXTRA_POSITION_MS, at),
        )
    }

    private fun attach(activity: Activity) {
        val mp = player ?: return
        val root = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        detach()
        if (ready && wantPlay) mp.start()
        // Ukuran mengikuti rasio video (tegak maupun mendatar).
        val ratio = if (mp.videoWidthSafe() > 0) mp.videoWidthSafe().toFloat() / mp.videoHeight else 16f / 9f
        val w: Int
        val h: Int
        if (ratio >= 1f) {
            w = Ui.dp(activity, 200)
            h = (w / ratio).toInt().coerceAtLeast(Ui.dp(activity, 112))
        } else {
            h = Ui.dp(activity, 220)
            w = (h * ratio).toInt().coerceAtLeast(Ui.dp(activity, 124))
        }
        val margin = Ui.dp(activity, 12).toFloat()
        val box = FrameLayout(activity).apply {
            val radius = Ui.dp(activity, 14).toFloat()
            val accent = com.vails.core.theme.ThemeManager.current.colors.accent
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.BLACK)
                cornerRadius = radius
            }
            foreground = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = radius
                setStroke(Ui.dp(activity, 2), accent)
            }
            clipToOutline = true
            elevation = Ui.dp(activity, 16).toFloat()
        }
        val video = TextureView(activity)
        video.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            private var surface: Surface? = null
            override fun onSurfaceTextureAvailable(t: SurfaceTexture, width: Int, height: Int) {
                surface = Surface(t).also { if (player === mp) mp.setSurface(it) }
            }
            override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, width: Int, height: Int) = Unit
            override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean {
                if (player === mp) mp.setSurface(null)
                surface?.release()
                return true
            }
            override fun onSurfaceTextureUpdated(t: SurfaceTexture) = Unit
        }
        box.addView(video, FrameLayout.LayoutParams(w, h))

        fun button(label: String, gravity: Int, onTap: (TextView) -> Unit) {
            val b = TextView(activity).apply {
                text = label
                setTextColor(Color.WHITE)
                setBackgroundColor(0x99000000.toInt())
                textSize = 16f
                this.gravity = Gravity.CENTER
                setOnClickListener { onTap(this) }
            }
            box.addView(b, FrameLayout.LayoutParams(Ui.dp(activity, 40), Ui.dp(activity, 40), gravity))
        }
        button(if (wantPlay) "❚❚" else "▶", Gravity.BOTTOM or Gravity.START) { b ->
            wantPlay = !wantPlay
            if (ready) if (wantPlay) mp.start() else mp.pause()
            b.text = if (wantPlay) "❚❚" else "▶"
        }
        button("⤢", Gravity.BOTTOM or Gravity.END) { expand(activity) }
        button("✕", Gravity.TOP or Gravity.END) { close() }

        // Geser bebas, lalu menempel ke tepi kiri/kanan terdekat.
        val slop = ViewConfiguration.get(activity).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var baseX = 0f
        var baseY = 0f
        box.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; baseX = v.x; baseY = v.y
                }
                MotionEvent.ACTION_MOVE -> if (abs(e.rawX - downX) > slop || abs(e.rawY - downY) > slop) {
                    v.x = (baseX + e.rawX - downX).coerceIn(0f, (root.width - v.width).coerceAtLeast(0).toFloat())
                    v.y = (baseY + e.rawY - downY).coerceIn(0f, (root.height - v.height).coerceAtLeast(0).toFloat())
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val maxX = root.width - v.width - margin
                    val maxY = root.height - v.height - margin
                    val x = v.x.coerceIn(margin, maxX.coerceAtLeast(margin))
                    val y = v.y.coerceIn(margin, maxY.coerceAtLeast(margin))
                    val dx = minOf(x - margin, maxX - x)
                    val dy = minOf(y - margin, maxY - y)
                    posX = if (dx <= dy) { if (x - margin < maxX - x) margin else maxX } else x
                    posY = if (dy < dx) { if (y - margin < maxY - y) margin else maxY } else y
                    v.animate().x(posX).y(posY).setDuration(180).start()
                }
            }
            true
        }
        root.addView(box, FrameLayout.LayoutParams(w, h))
        view = box
        box.post {
            box.x = if (posX >= 0f) posX.coerceAtMost((root.width - w).toFloat()) else root.width - w - margin
            box.y = if (posY >= 0f) posY.coerceAtMost((root.height - h).toFloat()) else root.height - h - margin * 6
        }
    }

    override fun onActivityResumed(activity: Activity) {
        if (activity is ViewerHost) close() else attach(activity)
    }

    override fun onActivityPaused(activity: Activity) {
        detach()
        // Aplikasi ke latar atau pindah layar: jeda; layar berikutnya melanjutkan.
        if (ready) player?.pause()
    }

    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
