package com.vails.features.editor

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.SurfaceView

/**
 * Preview berefek saat video diputar: salin frame pemutar, render di thread sendiri, tampilkan.
 * Frame yang tidak terkejar dilewati, dan resolusi diturunkan bila render lambat.
 */
internal class LivePreview(
    context: Context,
    private val video: SurfaceView,
    /** null = tidak ada editan, tampilkan video asli. Dipanggil di main thread. */
    private val frameState: () -> Pair<EditState, Long>?,
    private val outputHeight: () -> Int,
    private val show: (Bitmap?) -> Unit,
) {
    private val renderer = PhotoRenderer(context.applicationContext)
    private val main = Handler(Looper.getMainLooper())
    private var thread: HandlerThread? = null
    private var worker: Handler? = null
    private var generation = 0
    private var side = 360
    private val tick = Runnable { grab() }

    fun start() {
        stop()
        val t = HandlerThread("vails-live").apply { start() }
        thread = t
        worker = Handler(t.looper)
        grab()
    }

    fun stop() {
        generation++
        main.removeCallbacks(tick)
        thread?.quitSafely()
        thread = null
        worker = null
    }

    private fun later(ms: Long) {
        main.removeCallbacks(tick)
        main.postDelayed(tick, ms)
    }

    private fun grab() {
        val handler = worker ?: return
        val run = generation
        val wanted = frameState()
        if (wanted == null) {
            show(null)
            return later(200)
        }
        val w = video.width
        val h = video.height
        if (w <= 0 || h <= 0 || !video.holder.surface.isValid) return later(100)
        val k = minOf(1f, side.toFloat() / maxOf(w, h))
        val (state, time) = wanted
        val height = outputHeight()
        val started = SystemClock.uptimeMillis()
        runCatching {
            val raw = Bitmap.createBitmap((w * k).toInt().coerceAtLeast(2), (h * k).toInt().coerceAtLeast(2), Bitmap.Config.ARGB_8888)
            PixelCopy.request(video, raw, { result ->
                val out = if (result != PixelCopy.SUCCESS) null
                else runCatching { renderer.renderVideoFrame(raw, state, time, height) }.getOrNull()
                main.post {
                    if (run != generation) return@post
                    if (out == null) return@post later(100)
                    show(out)
                    val spent = SystemClock.uptimeMillis() - started
                    if (spent > 90) side = maxOf(144, side * 4 / 5) else if (spent < 40) side = minOf(540, side * 6 / 5)
                    later((33 - spent).coerceAtLeast(0))
                }
            }, handler)
        }.onFailure { later(200) }
    }
}
