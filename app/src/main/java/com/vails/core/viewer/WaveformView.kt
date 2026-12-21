package com.vails.core.viewer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import com.vails.contract.TimeFormat
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Waveform scrubber audio (Floating Glass Stage §4.3): bagian terputar beraksen, penanda catatan (warn, di atas),
 * chip hook (di bawah), pita + gagang A-B yang bisa digeser, dan pratinjau waktu mengambang saat menyeret.
 * Ketuk/seret = seek. Tanpa data puncak, menggambar garis datar.
 */
class WaveformView(context: Context) : View(context) {
    var peaks: FloatArray? = null
        set(v) { field = v; invalidate() }
    var durationMs = 0L
    var positionMs = 0L
        set(v) { field = v; invalidate() }
    var markersMs: List<Long> = emptyList()
        set(v) { field = v; invalidate() }
    var hooksMs: List<Long> = emptyList()
        set(v) { field = v; invalidate() }
    var abRange: Pair<Long, Long>? = null
        set(v) { field = v; invalidate() }

    var onSeek: ((Long) -> Unit)? = null
    var onSeekBy: ((Long) -> Unit)? = null
    var onAbChange: ((Long, Long) -> Unit)? = null

    var colorBar = 0xFF7C8CFF.toInt()
    var colorPlayed = 0xFF38BDF8.toInt()
    var colorMarker = 0xFFFBBF24.toInt()
    var colorHook = 0xFF38BDF8.toInt()
    var colorBand = 0x4D7C8CFF
    var colorBubbleBg = 0xF21B1E2C.toInt()
    var colorBubbleText = 0xFFE8EAF6.toInt()
    var bubbleTypeface: Typeface = Typeface.MONOSPACE

    private enum class Drag { NONE, SEEK, A, B }

    private val density = context.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val rect = RectF()
    private var drag = Drag.NONE
    private var dragAb: Pair<Long, Long>? = null
    private var bubbleMs = -1L

    init {
        contentDescription = "Waveform. Geser untuk mencari posisi; aksi gulir maju atau mundur 10 detik"
    }

    // Cubit dua jari = zoom puncak (1x-8x); jendela mengikuti posisi putar.
    private var zoomX = 1f
    private var startMs = 0f
    private var pinched = false
    private val spanMs: Float get() = durationMs / zoomX
    private val pinch = android.view.ScaleGestureDetector(context, object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: android.view.ScaleGestureDetector): Boolean {
            if (durationMs <= 0 || width <= 0) return false
            val anchor = startMs + d.focusX / width * spanMs
            zoomX = (zoomX * d.scaleFactor).coerceIn(1f, 8f)
            startMs = (anchor - d.focusX / width * spanMs).coerceIn(0f, durationMs - spanMs)
            invalidate()
            return true
        }
    })

    private fun xFor(ms: Long): Float = if (durationMs > 0) width * (ms - startMs) / spanMs else 0f

    private fun msFor(x: Float): Long =
        if (width <= 0) 0L else (startMs + x.coerceIn(0f, width.toFloat()) / width * spanMs).toLong().coerceIn(0L, durationMs)

    /** Rata-rata puncak di sekitar [ms] (0..1), dipakai ambient glow untuk berdenyut mengikuti amplitudo. */
    fun amplitudeAt(ms: Long): Float {
        val p = peaks ?: return 0f
        if (p.isEmpty() || durationMs <= 0L) return 0f
        val c = ((ms.toFloat() / durationMs) * p.size).toInt().coerceIn(0, p.size - 1)
        var s = 0f
        var n = 0
        for (i in max(0, c - 2)..min(p.size - 1, c + 2)) { s += p[i]; n++ }
        return if (n == 0) 0f else (s / n).coerceIn(0f, 1f)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val mid = h / 2f
        val p = peaks
        if (zoomX > 1f && drag == Drag.NONE && !pinch.isInProgress && (positionMs < startMs || positionMs > startMs + spanMs)) {
            startMs = positionMs - spanMs * 0.1f
        }
        startMs = startMs.coerceIn(0f, max(0f, durationMs - spanMs))
        val playedX = xFor(positionMs)
        val ab = dragAb ?: abRange

        // pita rentang A-B (aksen α 0.3)
        if (ab != null && durationMs > 0) {
            paint.style = Paint.Style.FILL
            paint.color = colorBand
            canvas.drawRect(xFor(ab.first), 0f, xFor(ab.second), h, paint)
        }

        val n = p?.size ?: 0
        paint.style = Paint.Style.FILL
        paint.strokeWidth = if (n > 0) (w / n * zoomX * 0.6f).coerceAtLeast(2f) else 3f
        if (n == 0) {
            paint.color = colorBar
            canvas.drawLine(0f, mid, w, mid, paint)
        } else {
            val step = w / n
            for (i in 0 until n) {
                val x = if (durationMs > 0) xFor(((i + 0.5f) / n * durationMs).toLong()) else step * i + step / 2f
                if (x < -step * zoomX || x > w + step * zoomX) continue
                val half = (p!![i] * (mid - 4f)).coerceAtLeast(2f)
                paint.color = if (x <= playedX) colorPlayed else colorBar
                canvas.drawLine(x, mid - half, x, mid + half, paint)
            }
        }

        if (durationMs > 0) {
            // penanda catatan (warn) di tepi atas
            paint.color = colorMarker
            paint.strokeWidth = 3f
            markersMs.forEach { m ->
                val x = xFor(m)
                canvas.drawLine(x, 0f, x, h * 0.22f, paint)
            }
            // chip hook di tepi bawah
            paint.color = colorHook
            val cw = 16f * density
            val ch = 10f * density
            hooksMs.forEach { m ->
                val x = xFor(m)
                rect.set(x - cw / 2f, h - ch - 2f * density, x + cw / 2f, h - 2f * density)
                canvas.drawRoundRect(rect, ch / 2f, ch / 2f, paint)
            }
        }

        paint.color = colorPlayed
        paint.strokeWidth = 4f
        canvas.drawLine(playedX, 0f, playedX, h, paint)

        // gagang A-B: A di atas, B di bawah supaya tetap terpisah saat berdekatan
        if (ab != null && durationMs > 0) {
            paint.strokeWidth = 2f * density
            paint.color = colorPlayed
            val xa = xFor(ab.first)
            val xb = xFor(ab.second)
            canvas.drawLine(xa, 0f, xa, h, paint)
            canvas.drawLine(xb, 0f, xb, h, paint)
            val r = 7f * density
            canvas.drawCircle(xa, h * 0.28f, r, paint)
            canvas.drawCircle(xb, h * 0.72f, r, paint)
        }

        // pratinjau waktu mengambang saat menyeret
        if (bubbleMs >= 0 && durationMs > 0) {
            paint.typeface = bubbleTypeface
            paint.textSize = 12f * density
            paint.style = Paint.Style.FILL
            val label = TimeFormat.clock(bubbleMs)
            val tw = paint.measureText(label)
            val padX = 8f * density
            val bw = tw + padX * 2f
            val bh = 22f * density
            val cx = xFor(bubbleMs).coerceIn(bw / 2f, max(bw / 2f, w - bw / 2f))
            rect.set(cx - bw / 2f, 4f * density, cx + bw / 2f, 4f * density + bh)
            paint.color = colorBubbleBg
            canvas.drawRoundRect(rect, bh / 2f, bh / 2f, paint)
            paint.color = colorBubbleText
            canvas.drawText(label, cx - tw / 2f, rect.centerY() + paint.textSize * 0.35f, paint)
            paint.typeface = null
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (durationMs <= 0) return false
        pinch.onTouchEvent(e)
        if (e.actionMasked == MotionEvent.ACTION_DOWN) pinched = false
        if (e.pointerCount > 1) {
            parent?.requestDisallowInterceptTouchEvent(true)
            pinched = true
            drag = Drag.NONE
            dragAb = null
            bubbleMs = -1L
            invalidate()
        }
        if (pinched) return true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val hit = 24f * density
                val ab = abRange
                drag = Drag.NONE
                if (ab != null) {
                    val da = abs(e.x - xFor(ab.first))
                    val db = abs(e.x - xFor(ab.second))
                    drag = when {
                        da <= hit && da <= db -> Drag.A
                        db <= hit -> Drag.B
                        else -> Drag.NONE
                    }
                }
                if (drag == Drag.NONE) {
                    drag = Drag.SEEK
                    // ketuk chip hook = lompat tepat ke hook
                    val hook = if (e.y > height * 0.6f) hooksMs.minByOrNull { abs(xFor(it) - e.x) } else null
                    val target = if (hook != null && abs(xFor(hook) - e.x) <= hit) hook else msFor(e.x)
                    bubbleMs = target
                    onSeek?.invoke(target)
                } else {
                    dragAb = abRange
                    bubbleMs = if (drag == Drag.A) ab!!.first else ab!!.second
                }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                val ms = msFor(e.x)
                when (drag) {
                    Drag.SEEK -> { bubbleMs = ms; onSeek?.invoke(ms) }
                    Drag.A -> dragAb?.let { (_, b) -> val a = ms.coerceIn(0L, max(0L, b - MIN_AB_MS)); dragAb = a to b; bubbleMs = a }
                    Drag.B -> dragAb?.let { (a, _) -> val b = ms.coerceIn(min(durationMs, a + MIN_AB_MS), durationMs); dragAb = a to b; bubbleMs = b }
                    Drag.NONE -> Unit
                }
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val finished = dragAb
                val wasAb = drag == Drag.A || drag == Drag.B
                drag = Drag.NONE
                bubbleMs = -1L
                dragAb = null
                if (wasAb && finished != null && e.actionMasked == MotionEvent.ACTION_UP) {
                    abRange = finished
                    onAbChange?.invoke(finished.first, finished.second)
                }
                invalidate()
            }
        }
        return true
    }

    @Suppress("DEPRECATION")
    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.addAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        info.addAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        when (action) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> { onSeekBy?.invoke(10_000L); return true }
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> { onSeekBy?.invoke(-10_000L); return true }
        }
        return super.performAccessibilityAction(action, arguments)
    }

    companion object {
        private const val MIN_AB_MS = 500L
    }
}
