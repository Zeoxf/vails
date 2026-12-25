package com.vails.core.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.abs

/**
 * Perbandingan A/B: mode SPLIT (garis pembagi bisa digeser) atau TOGGLE (ketuk untuk bolak-balik).
 * Zoom/geser dibagi sama ke A dan B, jadi memperbesar = membandingkan potongan (crop) yang sama.
 */
class CompareView(context: Context) : View(context) {

    enum class Mode { SPLIT, TOGGLE }

    var a: Bitmap? = null
        set(v) { field = v; invalidate() }
    var b: Bitmap? = null
        set(v) { field = v; invalidate() }
    var mode = Mode.SPLIT
        set(v) { field = v; invalidate() }

    private var split = 0.5f
    private var showB = false
    private var scale = 1f
    private var tx = 0f
    private var ty = 0f
    private var draggingDivider = false

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 4f; color = 0xFFFFFFFF.toInt() }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); textSize = 14f * resources.displayMetrics.density }
    private val labelBg = Paint().apply { color = 0x99000000.toInt() }
    private val dest = RectF()
    private val grabPx = 48f * resources.displayMetrics.density
    private val d = resources.displayMetrics.density
    private val handleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE6FFFFFF.toInt() }
    private val handleArrow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF222222.toInt() }

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val s2 = (scale * d.scaleFactor).coerceIn(1f, 8f)
            val cx = width / 2f
            val cy = height / 2f
            tx = (d.focusX - cx) - ((d.focusX - cx) - tx) * s2 / scale
            ty = (d.focusY - cy) - ((d.focusY - cy) - ty) * s2 / scale
            scale = s2
            clampPan()
            invalidate()
            return true
        }
    })

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean {
            draggingDivider = mode == Mode.SPLIT && abs(e.x - split * width) <= grabPx
            return true
        }

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            if (mode == Mode.TOGGLE) { showB = !showB; invalidate() }
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            scale = 1f; tx = 0f; ty = 0f
            invalidate()
            return true
        }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (scaleDetector.isInProgress) return false
            if (draggingDivider) {
                split = (e2.x / width).coerceIn(0.02f, 0.98f)
            } else if (scale > 1f) {
                tx -= dx; ty -= dy
                clampPan()
            }
            invalidate()
            return true
        }
    })

    private fun clampPan() {
        val mx = (width * scale - width).coerceAtLeast(0f) / 2f
        val my = (height * scale - height).coerceAtLeast(0f) / 2f
        tx = tx.coerceIn(-mx, mx)
        ty = ty.coerceIn(-my, my)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(e)
        gestures.onTouchEvent(e)
        return true
    }

    /** Kotak "fit center" berdasarkan bitmap A (B digambar ke kotak yang sama agar sejajar). */
    private fun fitRect(ref: Bitmap) {
        val s = minOf(width.toFloat() / ref.width, height.toFloat() / ref.height)
        val w = ref.width * s
        val h = ref.height * s
        dest.set((width - w) / 2f, (height - h) / 2f, (width + w) / 2f, (height + h) / 2f)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(0xFF000000.toInt())
        val ba = a
        val bb = b
        val ref = ba ?: bb ?: return
        fitRect(ref)
        val cx = width / 2f
        val cy = height / 2f

        fun drawBmp(bmp: Bitmap?, clipL: Float, clipR: Float) {
            if (bmp == null) return
            canvas.save()
            canvas.clipRect(clipL, 0f, clipR, height.toFloat())
            canvas.translate(tx, ty)
            canvas.scale(scale, scale, cx, cy)
            canvas.drawBitmap(bmp, null, dest, paint)
            canvas.restore()
        }

        when (mode) {
            Mode.SPLIT -> {
                val x = split * width
                drawBmp(ba, 0f, x)
                drawBmp(bb, x, width.toFloat())
                canvas.drawLine(x, 0f, x, height.toFloat(), line)
                val cy = height / 2f
                canvas.drawCircle(x, cy, 24f * d, handleFill)   // gagang 48dp
                val a = 6f * d
                val tri = android.graphics.Path().apply {
                    moveTo(x - 4f * d, cy); lineTo(x - 4f * d - a, cy - a); lineTo(x - 4f * d - a, cy + a); close()
                    moveTo(x + 4f * d, cy); lineTo(x + 4f * d + a, cy - a); lineTo(x + 4f * d + a, cy + a); close()
                }
                canvas.drawPath(tri, handleArrow)
                tag(canvas, "A", 16f * d)
                tag(canvas, "B", width - 16f * d - label.measureText("B") - 24f * d)
            }
            Mode.TOGGLE -> {
                drawBmp(if (showB) bb else ba, 0f, width.toFloat())
                tag(canvas, if (showB) "B" else "A", 16f * d)
            }
        }
    }

    private fun tag(canvas: Canvas, text: String, x: Float) {
        val w = label.measureText(text)
        val top = 96f * d   // di bawah pill atas
        val r = RectF(x, top, x + w + 24f * d, top + 28f * d)
        canvas.drawRoundRect(r, 12f * d, 12f * d, labelBg)
        canvas.drawText(text, x + 12f * d, top + 20f * d, label)
    }

    /** Komposit tirai saat ini (termasuk label), dipakai Snapshot saat Comparing. */
    fun snapshot(): Bitmap? {
        if (width <= 0 || height <= 0) return null
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        draw(Canvas(bmp))
        return bmp
    }
}
