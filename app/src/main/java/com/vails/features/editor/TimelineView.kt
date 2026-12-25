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

        /** Awal jendela zoom: playhead di tengah, dijepit ke panjang timeline. */
        fun windowStart(now: Long, span: Long, length: Long) = (now - span / 2).coerceIn(0L, maxOf(0L, length - span))

        fun <T> moved(list: List<T>, from: Int, to: Int) = list.toMutableList().also { it.add(to, it.removeAt(from)) }

        /** Perbesaran timeline; bertahan antar-rebuild panel. */
        var zoom = 1

        /** Klip sambungan yang memuat [ms]; klip pertama mulai di [first]. Null = video utama. */
        fun clipAt(ms: Long, first: Long, lengths: List<Long>): Int? {
            var start = first
            lengths.forEachIndexed { i, length ->
                if (ms >= start && ms < start + length) return i
                start += length
            }
            return null
        }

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
    private val selectedClip: Int = -1,
    private val pickClip: (Int) -> Unit = {},
    private val moveKey: (Long, Long) -> Unit = { _, _ -> },
    private val moveClip: (Int, Int) -> Unit = { _, _ -> },
    /** index -1 = video utama; [start] true = ujung awal; delta dalam ms. */
    private val trim: (Int, Boolean, Long) -> Unit = { _, _, _ -> },
) : View(context) {
    private var edge: Pair<Int, Boolean>? = null
    private var edgeX = 0f
    private var pinched = false
    private var hold: Runnable? = null
    private var pinch = 1f
    private val scaler = android.view.ScaleGestureDetector(context, object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: android.view.ScaleGestureDetector): Boolean {
            pinch *= detector.scaleFactor
            return true
        }
    })

    /** Ujung klip video di dekat [px], yang terdekat lebih dulu. */
    private fun edgeAt(px: Float): Pair<Int, Boolean>? {
        if (!session.hasVideo) return null
        val edges = ArrayList<Pair<Float, Pair<Int, Boolean>>>()
        edges.add(x(session.engine.state.inMs) to (-1 to true))
        edges.add(x(session.endMs) to (-1 to false))
        var start = session.endMs
        session.engine.state.clips.forEachIndexed { i, c ->
            edges.add(x(start) + 8 * d to (i to true))
            start += c.lengthMs
            edges.add(x(start) - 8 * d to (i to false))
        }
        return edges.filter { kotlin.math.abs(it.first - px) <= 14 * d }.minByOrNull { kotlin.math.abs(it.first - px) }?.second
    }

    private fun cancelHold() {
        hold?.let { removeCallbacks(it) }
        hold = null
    }

    /** Jendela zoom dipusatkan di playhead saat view dibuat, dan diam selama disentuh. */
    private val span = (session.lengthMs / TimelineLayer.zoom).coerceAtLeast(1)
    private val origin = TimelineLayer.windowStart(session.timeMs, span, session.lengthMs)
    private var dragged: Int? = null
    private var heldKey: Long? = null
    private var downX = 0f
    private var downY = 0f
    private val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
    private val d = resources.displayMetrics.density
    private val gutter = 56 * d
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11 * d }

    private fun x(ms: Long) = gutter + ((ms - origin).toFloat() / span).coerceIn(0f, 1f) * (width - gutter)
    private fun msAt(px: Float) = origin + (((px - gutter) / (width - gutter)).coerceIn(0f, 1f) * span).toLong()
    private fun clipUnder(px: Float) = TimelineLayer.clipAt(msAt(px),
        if (session.isTimed) session.endMs else session.lengthMs, session.engine.state.clips.map { it.lengthMs })

    /** Batang klip membulat; [part] 0/1 = paruh atas/bawah lajur, null = penuh. */
    private fun bar(c: Canvas, lane: Int, from: Long, to: Long, color: Int, name: String = "", part: Int? = null) {
        val h = height / 4f
        var top = lane * h + 4 * d
        var bottom = (lane + 1) * h - 4 * d
        if (part != null) {
            val half = (bottom - top) / 2
            if (part == 0) bottom = top + half - d else top += half + d
        }
        paint.color = color
        c.drawRoundRect(x(from) + d, top, x(to) - d, bottom, 8 * d, 8 * d, paint)
        if (name.isNotEmpty() && x(to) - x(from) > paint.measureText(name) + 12 * d) {
            paint.color = ThemeManager.current.colors.onPrimary
            c.drawText(name, x(from) + 8 * d, (top + bottom) / 2 + 4 * d, paint)
        }
    }

    /** Petak frame di atas batang klip; [from]..[to] posisi timeline, [inMs]..[outMs] waktu sumber. */
    private fun frames(c: Canvas, uri: android.net.Uri, from: Long, to: Long, inMs: Long, outMs: Long) {
        val h = height / 4f
        val top = h + 8 * d
        val bottom = 2 * h - 8 * d
        val left = x(from) + 3 * d
        val span = x(to) - 3 * d - left
        val first = inMs + (maxOf(from, origin) - from)
        val last = outMs - (to - minOf(to, origin + this.span))
        if (span <= 4 * d || bottom <= top) return
        val count = (span / ((bottom - top) * 1.6f)).toInt().coerceIn(1, 8)
        val cell = span / count
        TimelineLayer.times(first, last, count).forEachIndexed { i, ms ->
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
        val row = selected.ordinal + 1
        // Latar lajur dan kepala lajur; lajur terpilih diberi warna primary.
        listOf(if (session.isTimed) "Video" else "Foto", "Overlay", "Audio").forEachIndexed { i, name ->
            val top = (i + 1) * lane + 2 * d
            val bottom = (i + 2) * lane - 2 * d
            paint.color = theme.surfaceHigh
            canvas.drawRoundRect(gutter, top, width.toFloat(), bottom, 8 * d, 8 * d, paint)
            paint.color = if (i + 1 == row) theme.primary else theme.outline
            canvas.drawRoundRect(0f, top, gutter - 4 * d, bottom, 8 * d, 8 * d, paint)
            paint.color = if (i + 1 == row) theme.onPrimary else theme.onBackground
            canvas.drawText(name, (gutter - 4 * d - paint.measureText(name)) / 2, (top + bottom) / 2 + 4 * d, paint)
        }
        // Ruler: garis besar berlabel, empat garis kecil di tiap selang.
        paint.color = theme.muted
        val ticks = TimelineLayer.ticks((width - gutter) / d)
        for (i in 0..ticks * 5) {
            val t = origin + span * i / (ticks * 5)
            val major = i % 5 == 0
            canvas.drawRect(x(t), lane - (if (major) 10 else 5) * d, x(t) + d, lane - 2 * d, paint)
            if (major && i < ticks * 5) canvas.drawText(TimeFormat.clock(t), x(t) + 3 * d, lane - 14 * d, paint)
        }
        val from = if (session.isTimed) st.inMs else 0
        val to = if (session.isTimed) session.endMs else length
        fun clipped(a: Long, b: Long, draw: () -> Unit) {
            val save = canvas.save()
            canvas.clipPath(Path().apply {
                addRoundRect(x(a) + d, lane + 4 * d, x(b) - d, 2 * lane - 4 * d, 8 * d, 8 * d, Path.Direction.CW)
            })
            draw()
            canvas.restoreToCount(save)
        }
        if (session.source != null) bar(canvas, 1, from, to, theme.primary)
        session.source?.takeIf { session.hasVideo }?.let { clipped(from, to) { frames(canvas, it, from, to, from, to) } }
        var start = to
        st.clips.forEachIndexed { i, c ->
            val end = start + c.lengthMs
            bar(canvas, 1, start, end, if (i % 2 == 0) theme.accent else theme.primary)
            val at = start
            clipped(at, end) { frames(canvas, android.net.Uri.parse(c.uri), at, end, c.inMs, c.outMs) }
            if (selected == TimelineLayer.VIDEO && i == selectedClip) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 3 * d
                paint.color = theme.onBackground
                canvas.drawRoundRect(x(at) + 2 * d, lane + 5 * d, x(end) - 2 * d, 2 * lane - 5 * d, 7 * d, 7 * d, paint)
                paint.style = Paint.Style.FILL
            }
            start = end
        }
        if (st.overlay.isNotEmpty()) bar(canvas, 2, 0, length, theme.accent, "Overlay")
        val two = st.track2.isNotEmpty()
        if (session.isTimed) bar(canvas, 3, from, to, theme.ok, "Audio utama", if (two) 0 else null)
        if (two) bar(canvas, 3, st.track2OffsetMs, length, theme.warn, "Track 2", 1)
        (st.exposureKeys + st.contrastKeys + st.saturationKeys).filter { it.timeMs in origin..origin + span }.forEach { diamond(canvas, x(it.timeMs), lane * 1.35f, theme.onBackground) }
        st.fx.flatMap { it.allKeys }.filter { it.timeMs in origin..origin + span }.forEach { diamond(canvas, x(it.timeMs), lane * 1.7f, theme.warn) }
        // Garis bantu saat ujung klip diseret.
        if (edge != null) {
            paint.color = theme.warn
            canvas.drawRect(edgeX - 2 * d, lane, edgeX + 2 * d, 2 * lane, paint)
        }
        // Playhead dengan penanda waktu di ruler.
        val head = x(session.timeMs)
        paint.color = theme.bad
        canvas.drawRect(head - d, 18 * d, head + d, height.toFloat(), paint)
        val time = TimeFormat.clock(session.timeMs)
        val wide = paint.measureText(time) + 12 * d
        val left = (head - wide / 2).coerceIn(0f, maxOf(0f, width - wide))
        canvas.drawRoundRect(left, 0f, left + wide, 18 * d, 9 * d, 9 * d, paint)
        paint.color = theme.onPrimary
        canvas.drawText(time, left + 6 * d, 13 * d, paint)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (width <= gutter) return false
        parent.requestDisallowInterceptTouchEvent(true)
        // Cubit dua jari = zoom 1x/2x/4x.
        scaler.onTouchEvent(e)
        if (e.actionMasked == MotionEvent.ACTION_POINTER_DOWN) { pinched = true; cancelHold(); edge = null; dragged = null }
        if (pinched) {
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
                pinched = false
                val zoom = TimelineLayer.zoom
                TimelineLayer.zoom = if (pinch > 1.2f) minOf(4, zoom * 2) else if (pinch < .8f) maxOf(1, zoom / 2) else zoom
                pinch = 1f
                post { released() }
            }
            return true
        }
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            val lane = TimelineLayer.at(e.y, height.toFloat()) == TimelineLayer.VIDEO
            edge = if (lane) edgeAt(e.x) else null
            edgeX = e.x
            if (lane && edge == null && e.x >= gutter) clipUnder(e.x)?.let { index ->
                // Tahan diam = angkat klip untuk dipindah.
                hold = Runnable {
                    dragged = index
                    performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                }.also { postDelayed(it, android.view.ViewConfiguration.getLongPressTimeout().toLong()) }
            }
        }
        if (e.actionMasked == MotionEvent.ACTION_MOVE && kotlin.math.abs(e.x - downX) >= slop) cancelHold()
        if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) cancelHold()
        val side = edge
        if (side != null) {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) { downX = e.x; downY = e.y; dragged = null; heldKey = null }
            edgeX = e.x
            invalidate()
            if (e.actionMasked == MotionEvent.ACTION_UP) {
                edge = null
                val delta = ((e.x - downX) / (width - gutter) * span).toLong()
                if (kotlin.math.abs(e.x - downX) >= slop) post { trim(side.first, side.second, delta) }
            }
            if (e.actionMasked == MotionEvent.ACTION_CANCEL) edge = null
            return true
        }
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            downX = e.x; downY = e.y
            // Seret yang mulai di klip berbingkai = pindah urutan, bukan scrub.
            val st = session.engine.state
            // Penanda keyframe (paruh atas-tengah lajur Video) bisa diseret untuk mengubah waktunya.
            heldKey = if (e.y in height / 4f * 1.15f..height / 4f * 1.9f)
                (st.exposureKeys + st.contrastKeys + st.saturationKeys + st.fx.flatMap { it.allKeys })
                    .map { it.timeMs }.filter { it in origin..origin + span }
                    .minByOrNull { kotlin.math.abs(x(it) - e.x) }?.takeIf { kotlin.math.abs(x(it) - e.x) <= 10 * d }
            else null
            dragged = if (heldKey == null && selected == TimelineLayer.VIDEO && e.x >= gutter && TimelineLayer.at(e.y, height.toFloat()) == TimelineLayer.VIDEO)
                clipUnder(e.x)?.takeIf { it == selectedClip } else null
        }
        if (dragged == null && heldKey == null && (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_MOVE)) {
            scrub(msAt(e.x))
            invalidate()
        }
        val key = heldKey
        if (key != null && e.actionMasked == MotionEvent.ACTION_UP && kotlin.math.abs(e.x - downX) >= slop) {
            heldKey = null
            val to = msAt(e.x)
            post { moveKey(key, to) }
            return true
        }
        val held = dragged
        if (held != null && e.actionMasked == MotionEvent.ACTION_UP && kotlin.math.abs(e.x - downX) >= slop) {
            dragged = null
            val target = clipUnder(e.x)
            post { if (target != null && target != held) moveClip(held, target) else released() }
            return true
        }
        // Inspector mengikuti posisi akhir; ketukan (bukan seretan) juga memilih lajur.
        if (e.actionMasked == MotionEvent.ACTION_UP) {
            val tap = kotlin.math.abs(e.x - downX) < slop && kotlin.math.abs(e.y - downY) < slop
            // Ketuk dekat penanda keyframe = playhead melompat tepat ke waktunya.
            if (tap && TimelineLayer.at(e.y, height.toFloat()) == TimelineLayer.VIDEO) {
                val st = session.engine.state
                (st.exposureKeys + st.contrastKeys + st.saturationKeys + st.fx.flatMap { it.allKeys })
                    .minByOrNull { kotlin.math.abs(x(it.timeMs) - e.x) }
                    ?.takeIf { kotlin.math.abs(x(it.timeMs) - e.x) <= 12 * d }
                    ?.let { scrub(it.timeMs); invalidate() }
            }
            if (tap) TimelineLayer.at(e.y, height.toFloat())?.let { layer ->
                select(layer)
                if (layer == TimelineLayer.VIDEO && e.x >= gutter) clipUnder(e.x)?.let(pickClip)
            }
            post { released() }
        }
        return true
    }
}

/** Pindahkan key di [from] ke [to]; key lama di [to] tergantikan. */
fun List<Keyframe>.retimed(from: Long, to: Long): List<Keyframe> =
    if (from == to || none { it.timeMs == from }) this
    else filter { it.timeMs != to }.map { if (it.timeMs == from) it.copy(timeMs = to) else it }.sortedBy { it.timeMs }
