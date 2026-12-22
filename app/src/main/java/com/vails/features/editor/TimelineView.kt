package com.vails.features.editor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import com.vails.contract.TimeFormat

/** Ruler + track video/audio/overlay + penanda keyframe; sentuh/seret = scrub. */
class TimelineView(
    context: Context,
    private val session: EditorSession,
    private val scrub: (Long) -> Unit,
    private val released: () -> Unit,
) : View(context) {
    private val d = resources.displayMetrics.density
    private val gutter = 56 * d
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11 * d }

    private fun x(ms: Long) = gutter + (ms.toFloat() / session.lengthMs).coerceIn(0f, 1f) * (width - gutter)

    private fun bar(c: Canvas, lane: Int, from: Long, to: Long, color: Int) {
        val top = lane * height / 4f + 3 * d
        paint.color = color
        c.drawRoundRect(x(from), top, x(to), top + height / 4f - 6 * d, 4 * d, 4 * d, paint)
    }

    override fun onDraw(canvas: Canvas) {
        val st = session.engine.state
        val length = session.lengthMs
        val lane = height / 4f
        paint.color = Color.GRAY
        for (i in 0..4) {
            val t = length * i / 4
            canvas.drawLine(x(t), lane - 8 * d, x(t), lane, paint)
            if (i < 4) canvas.drawText(TimeFormat.clock(t), x(t) + 2 * d, lane - 10 * d, paint)
        }
        listOf(if (session.isTimed) "Video" else "Foto", "Audio", "Overlay").forEachIndexed { i, name ->
            canvas.drawText(name, 0f, (i + 1) * lane + lane / 2 + 4 * d, paint)
        }
        val from = if (session.isTimed) st.inMs else 0
        val to = if (session.isTimed) session.endMs else length
        if (session.source != null) bar(canvas, 1, from, to, Color.rgb(70, 140, 220))
        if (session.isTimed) bar(canvas, 2, from, to, Color.rgb(70, 170, 130))
        var start = to
        st.clips.forEachIndexed { i, c ->
            bar(canvas, 1, start, start + c.lengthMs, if (i % 2 == 0) Color.rgb(110, 175, 240) else Color.rgb(50, 110, 180))
            start += c.lengthMs
        }
        if (st.track2.isNotEmpty()) bar(canvas, 2, st.track2OffsetMs, length, Color.argb(190, 220, 150, 60))
        if (st.overlay.isNotEmpty()) bar(canvas, 3, 0, length, Color.rgb(160, 110, 210))
        paint.color = Color.WHITE
        (st.exposureKeys + st.contrastKeys + st.saturationKeys).forEach { key ->
            val cx = x(key.timeMs); val cy = lane * 1.5f; val r = 6 * d
            canvas.drawPath(Path().apply { moveTo(cx, cy - r); lineTo(cx + r, cy); lineTo(cx, cy + r); lineTo(cx - r, cy); close() }, paint)
        }
        paint.color = Color.rgb(230, 70, 70)
        canvas.drawRect(x(session.timeMs) - d, 0f, x(session.timeMs) + d, height.toFloat(), paint)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (width <= gutter) return false
        parent.requestDisallowInterceptTouchEvent(true)
        if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_MOVE) {
            scrub((((e.x - gutter) / (width - gutter)).coerceIn(0f, 1f) * session.lengthMs).toLong())
            invalidate()
        }
        // Inspector mengikuti posisi akhir.
        if (e.actionMasked == MotionEvent.ACTION_UP) post { released() }
        return true
    }
}
