package com.vails.features.editor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import com.vails.contract.TimeFormat
import com.vails.core.theme.ThemeManager

/** Lajur timeline di bawah ruler. */
enum class TimelineLayer(val label: String) {
    VIDEO("Video"), OVERLAY("Overlay"), AUDIO("Audio");

    companion object {
        /** Titik tengah [count] petak di dalam rentang sumber. */
        fun times(from: Long, to: Long, count: Int) = List(count) { from + (to - from) * (2 * it + 1) / (2 * count) }

        /** Jumlah selang ruler: satu label tiap ±64dp. */
        fun ticks(trackDp: Float) = (trackDp / 64f).toInt().coerceIn(2, 8)

        /** Lajur pada posisi [y]; null untuk ruler atau di luar view. */
        fun at(y: Float, height: Float): TimelineLayer? =
            if (height <= 0f || y < 0f) null else values().getOrNull((y / (height / 4f)).toInt() - 1)
    }
}

/** Ruler + track video/audio/overlay + penanda keyframe; sentuh/seret = scrub, ketuk lajur = pilih layer. */
class TimelineView(
    context: Context,
    private val session: EditorSession,
    private val scrub: (Long) -> Unit,
    private val selected: TimelineLayer,
    private val select: (TimelineLayer) -> Unit,
    private val released: () -> Unit,
) : View(context) {
    private var downX = 0f
    private var downY = 0f
    private val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
    private val d = resources.displayMetrics.density
    private val gutter = 56 * d
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11 * d }

    private fun x(ms: Long) = gutter + (ms.toFloat() / session.lengthMs).coerceIn(0f, 1f) * (width - gutter)

    private fun bar(c: Canvas, lane: Int, from: Long, to: Long, color: Int) {
        val h = height / 4f
        paint.color = color
        c.drawRoundRect(x(from), lane * h + 5 * d, x(to), (lane + 1) * h - 5 * d, 6 * d, 6 * d, paint)
    }

    /** Petak frame di atas batang klip; [from]..[to] posisi timeline, [inMs]..[outMs] waktu sumber. */
    private fun frames(c: Canvas, uri: android.net.Uri, from: Long, to: Long, inMs: Long, outMs: Long) {
        val h = height / 4f
        val top = h + 8 * d
        val bottom = 2 * h - 8 * d
        val left = x(from) + 3 * d
        val span = x(to) - 3 * d - left
        if (span <= 4 * d || bottom <= top) return
        val count = (span / ((bottom - top) * 1.6f)).toInt().coerceIn(1, 8)
        val cell = span / count
        TimelineLayer.times(inMs, outMs, count).forEachIndexed { i, ms ->
            val frame = TimelineThumbs.get(context, uri, ms) { postInvalidate() } ?: return@forEachIndexed
            // Potong tengah agar gambar tidak gepeng.
            val w = minOf(frame.width, (frame.height * cell / (bottom - top)).toInt()).coerceAtLeast(1)
            val tall = minOf(frame.height, (w * (bottom - top) / cell).toInt()).coerceAtLeast(1)
            val src = android.graphics.Rect((frame.width - w) / 2, (frame.height - tall) / 2, (frame.width + w) / 2, (frame.height + tall) / 2)
            c.drawBitmap(frame, src, android.graphics.RectF(left + i * cell, top, left + (i + 1) * cell, bottom), paint)
        }
    }

    private fun diamond(c: Canvas, cx: Float, cy: Float, color: Int) {
        val r = 5 * d
        paint.color = color
        c.drawPath(Path().apply { moveTo(cx, cy - r); lineTo(cx + r, cy); lineTo(cx, cy + r); lineTo(cx - r, cy); close() }, paint)
    }

    override fun onDraw(canvas: Canvas) {
        val theme = ThemeManager.current.colors
        val st = session.engine.state
        val length = session.lengthMs
        val lane = height / 4f
        paint.color = theme.outline
        for (i in 1..3) canvas.drawRoundRect(gutter, i * lane + 2 * d, width.toFloat(), (i + 1) * lane - 2 * d, 8 * d, 8 * d, paint)
        paint.color = theme.primary
        paint.alpha = 45
        val row = selected.ordinal + 1
        canvas.drawRoundRect(0f, row * lane + 2 * d, width.toFloat(), (row + 1) * lane - 2 * d, 8 * d, 8 * d, paint)
        paint.alpha = 255
        paint.color = theme.muted
        val ticks = TimelineLayer.ticks((width - gutter) / d)
        for (i in 0..ticks) {
            val t = length * i / ticks
            canvas.drawLine(x(t), lane - 8 * d, x(t), lane, paint)
            if (i < ticks) canvas.drawText(TimeFormat.clock(t), x(t) + 2 * d, lane - 10 * d, paint)
        }
        listOf(if (session.isTimed) "Video" else "Foto", "Overlay", "Audio").forEachIndexed { i, name ->
            canvas.drawText(name, 0f, (i + 1) * lane + lane / 2 + 4 * d, paint)
        }
        val from = if (session.isTimed) st.inMs else 0
        val to = if (session.isTimed) session.endMs else length
        if (session.source != null) bar(canvas, 1, from, to, theme.primary)
        session.source?.takeIf { session.hasVideo }?.let { frames(canvas, it, from, to, from, to) }
        var start = to
        st.clips.forEachIndexed { i, c ->
            bar(canvas, 1, start, start + c.lengthMs, if (i % 2 == 0) theme.accent else theme.primary)
            frames(canvas, android.net.Uri.parse(c.uri), start, start + c.lengthMs, c.inMs, c.outMs)
            start += c.lengthMs
        }
        if (st.overlay.isNotEmpty()) bar(canvas, 2, 0, length, theme.accent)
        if (session.isTimed) bar(canvas, 3, from, to, theme.ok)
        if (st.track2.isNotEmpty()) bar(canvas, 3, st.track2OffsetMs, length, theme.warn)
        (st.exposureKeys + st.contrastKeys + st.saturationKeys).forEach { diamond(canvas, x(it.timeMs), lane * 1.5f, theme.onBackground) }
        st.fx.flatMap { it.allKeys }.forEach { diamond(canvas, x(it.timeMs), lane * 1.8f, theme.warn) }
        // Bingkai lajur terpilih digambar di atas klip agar tetap terlihat.
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2 * d
        paint.color = theme.primary
        canvas.drawRoundRect(gutter + d, row * lane + 3 * d, width - d, (row + 1) * lane - 3 * d, 8 * d, 8 * d, paint)
        paint.style = Paint.Style.FILL
        paint.color = theme.bad
        canvas.drawRect(x(session.timeMs) - d, 0f, x(session.timeMs) + d, height.toFloat(), paint)
        canvas.drawCircle(x(session.timeMs), 5 * d, 5 * d, paint)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (width <= gutter) return false
        parent.requestDisallowInterceptTouchEvent(true)
        if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_MOVE) {
            scrub((((e.x - gutter) / (width - gutter)).coerceIn(0f, 1f) * session.lengthMs).toLong())
            invalidate()
        }
        if (e.actionMasked == MotionEvent.ACTION_DOWN) { downX = e.x; downY = e.y }
        // Inspector mengikuti posisi akhir; ketukan (bukan seretan) juga memilih lajur.
        if (e.actionMasked == MotionEvent.ACTION_UP) {
            val tap = kotlin.math.abs(e.x - downX) < slop && kotlin.math.abs(e.y - downY) < slop
            if (tap) TimelineLayer.at(e.y, height.toFloat())?.let(select)
            post { released() }
        }
        return true
    }
}
