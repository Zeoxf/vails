package com.vails.core.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View

/**
 * Corner zoom radar (Floating Glass Stage §4.2): peta mini foto 72×72dp dengan kotak viewport.
 * Seret di radar = pan cepat. [setViewport] menerima area terlihat yang dinormalisasi terhadap wadah stage (0..1).
 */
class RadarView(context: Context) : View(context) {

    var bitmap: Bitmap? = null
        set(v) { field = v; invalidate() }
    var frameColor: Int = 0xFF38BDF8.toInt()
        set(v) { field = v; invalidate() }
    var onPan: ((Float, Float) -> Unit)? = null
    var onTouching: ((Boolean) -> Unit)? = null

    private val d = resources.displayMetrics.density
    private val pad = 4 * d
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2 * d }
    private val shade = Paint().apply { color = 0x66000000 }
    private val vis = RectF(0f, 0f, 1f, 1f)
    private var holderW = 1
    private var holderH = 1

    fun setViewport(rect: RectF, hw: Int, hh: Int) {
        vis.set(rect); holderW = hw.coerceAtLeast(1); holderH = hh.coerceAtLeast(1)
        invalidate()
    }

    /** Kotak foto (fit center) dalam koordinat wadah ternormalisasi: left, top, width, height. */
    private fun photoInHolder(b: Bitmap): RectF {
        val s = minOf(holderW.toFloat() / b.width, holderH.toFloat() / b.height)
        val pw = b.width * s / holderW
        val ph = b.height * s / holderH
        return RectF((1 - pw) / 2f, (1 - ph) / 2f, (1 - pw) / 2f + pw, (1 - ph) / 2f + ph)
    }

    /** Kotak foto dalam piksel radar. */
    private fun photoInRadar(b: Bitmap): RectF {
        val aw = width - 2 * pad
        val ah = height - 2 * pad
        val s = minOf(aw / b.width, ah / b.height)
        val w = b.width * s
        val h = b.height * s
        return RectF((width - w) / 2f, (height - h) / 2f, (width + w) / 2f, (height + h) / 2f)
    }

    override fun onDraw(canvas: Canvas) {
        val b = bitmap ?: return
        val pr = photoInRadar(b)
        canvas.drawBitmap(b, null, pr, paint)
        val ph = photoInHolder(b)
        fun u(x: Float) = ((x - ph.left) / ph.width()).coerceIn(0f, 1f)
        fun v(y: Float) = ((y - ph.top) / ph.height()).coerceIn(0f, 1f)
        val box = RectF(
            pr.left + u(vis.left) * pr.width(), pr.top + v(vis.top) * pr.height(),
            pr.left + u(vis.right) * pr.width(), pr.top + v(vis.bottom) * pr.height(),
        )
        // redupkan area di luar viewport
        canvas.save()
        canvas.clipRect(box, android.graphics.Region.Op.DIFFERENCE)
        canvas.drawRect(pr, shade)
        canvas.restore()
        stroke.color = frameColor
        canvas.drawRect(box, stroke)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val b = bitmap ?: return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                onTouching?.invoke(true)
                val pr = photoInRadar(b)
                val ph = photoInHolder(b)
                val u = ((e.x - pr.left) / pr.width()).coerceIn(0f, 1f)
                val v = ((e.y - pr.top) / pr.height()).coerceIn(0f, 1f)
                onPan?.invoke(ph.left + u * ph.width(), ph.top + v * ph.height())
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> onTouching?.invoke(false)
        }
        return true
    }
}
