package com.vails.core.viewer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View

/** Waveform + playhead + tanda penanda. Sentuh/geser untuk seek. Tanpa data, menggambar garis datar. */
class WaveformView(context: Context) : View(context) {
    var peaks: FloatArray? = null
        set(v) { field = v; invalidate() }
    var durationMs = 0L
    var positionMs = 0L
        set(v) { field = v; invalidate() }
    var markersMs: List<Long> = emptyList()
        set(v) { field = v; invalidate() }
    var onSeek: ((Long) -> Unit)? = null

    var colorBar = 0xFF7C8CFF.toInt()
    var colorPlayed = 0xFF38BDF8.toInt()
    var colorMarker = 0xFFFBBF24.toInt()

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val mid = h / 2f
        val p = peaks
        val playedX = if (durationMs > 0) w * positionMs / durationMs else 0f
        val n = p?.size ?: 0
        paint.strokeWidth = if (n > 0) (w / n * 0.6f).coerceAtLeast(2f) else 3f
        if (n == 0) {
            paint.color = colorBar
            canvas.drawLine(0f, mid, w, mid, paint)
        } else {
            val step = w / n
            for (i in 0 until n) {
                val x = step * i + step / 2f
                val half = (p!![i] * (mid - 4f)).coerceAtLeast(2f)
                paint.color = if (x <= playedX) colorPlayed else colorBar
                canvas.drawLine(x, mid - half, x, mid + half, paint)
            }
        }
        paint.color = colorMarker
        paint.strokeWidth = 3f
        if (durationMs > 0) markersMs.forEach { m ->
            val x = w * m / durationMs
            canvas.drawLine(x, 0f, x, h * 0.22f, paint)
        }
        paint.color = colorPlayed
        paint.strokeWidth = 4f
        canvas.drawLine(playedX, 0f, playedX, h, paint)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (durationMs <= 0) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val f = (e.x / width).coerceIn(0f, 1f)
                onSeek?.invoke((f * durationMs).toLong())
            }
        }
        return true
    }
}
