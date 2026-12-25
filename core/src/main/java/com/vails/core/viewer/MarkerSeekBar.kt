package com.vails.core.viewer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.Bundle
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.ViewConfiguration
import android.widget.SeekBar
import kotlin.math.abs

/**
 * SeekBar dengan penanda catatan (berlian 8dp) dan pita rentang A-B (aksen α 0.3), sesuai Floating Glass Stage §4.1.
 * Ketuk dekat penanda memanggil [onMarkerTap] (Viewer: lompat + buka catatan).
 */
class MarkerSeekBar(context: Context) : SeekBar(context) {
    var markersMs: List<Long> = emptyList()
        set(v) { field = v; invalidate() }
    var abRange: Pair<Long, Long>? = null
        set(v) { field = v; invalidate() }
    var colorMarker: Int = 0xFFFBBF24.toInt()
    var colorBand: Int = 0x4D7C8CFF
    var onMarkerTap: ((Long) -> Unit)? = null
    var onSeekBy: ((Long) -> Unit)? = null

    private val density = context.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f

    private fun xFor(ms: Long): Float {
        val left = paddingLeft.toFloat()
        val span = (width - paddingLeft - paddingRight).coerceAtLeast(1).toFloat()
        return left + span * (ms.toFloat() / max.coerceAtLeast(1))
    }

    override fun onDraw(canvas: Canvas) {
        abRange?.let { (a, b) ->
            paint.style = Paint.Style.FILL
            paint.color = colorBand
            val cy = height / 2f
            canvas.drawRect(xFor(a), cy - 6 * density, xFor(b), cy + 6 * density, paint)
        }
        super.onDraw(canvas)
        if (markersMs.isEmpty() || max <= 1) return
        paint.style = Paint.Style.FILL
        paint.color = colorMarker
        val r = 4 * density   // berlian 8dp
        val cy = height / 2f
        for (ms in markersMs) {
            val x = xFor(ms.coerceIn(0L, max.toLong()))
            path.reset()
            path.moveTo(x, cy - r); path.lineTo(x + r, cy); path.lineTo(x, cy + r); path.lineTo(x - r, cy); path.close()
            canvas.drawPath(path, paint)
        }
    }

    /** Aksi aksesibilitas: gulir maju/mundur = seek ±10 detik (§9). */
    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        when (action) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> { onSeekBy?.invoke(10_000L); return true }
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> { onSeekBy?.invoke(-10_000L); return true }
        }
        return super.performAccessibilityAction(action, arguments)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> downX = event.x
            MotionEvent.ACTION_UP -> if (abs(event.x - downX) < slop) {
                val hit = markersMs.minByOrNull { abs(xFor(it) - event.x) }
                if (hit != null && abs(xFor(hit) - event.x) < 16 * density) onMarkerTap?.invoke(hit)
            }
        }
        return super.onTouchEvent(event)
    }
}
