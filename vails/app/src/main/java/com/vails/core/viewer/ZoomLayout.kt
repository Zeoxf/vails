package com.vails.core.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.FrameLayout
import kotlin.math.abs

/**
 * Pembungkus zoom/geser untuk satu anak (foto, video, panel). Mengurus pinch-zoom, geser saat diperbesar,
 * ketuk tunggal (tampil/sembunyi kontrol) dan ketuk dua kali per zona ([Zone]).
 * Anak harus di-center (layout_gravity center); transformasi lewat scale/translation anak.
 */
class ZoomLayout(context: Context) : FrameLayout(context) {

    var maxScale = 6f
    var zoomEnabled = true
    var onSingleTap: (() -> Unit)? = null
    var onDoubleTap: ((Zone, Float, Float) -> Unit)? = null
    var onZoomChanged: ((Float) -> Unit)? = null

    var scale = 1f
        private set
    private var tx = 0f
    private var ty = 0f

    private val content: View? get() = if (childCount > 0) getChildAt(0) else null

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            if (!zoomEnabled) return false
            zoomTo(scale * d.scaleFactor, d.focusX, d.focusY)
            return true
        }
    })

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            onSingleTap?.invoke()
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            onDoubleTap?.invoke(Zone.of(e.x, width), e.x, e.y)
            return true
        }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (scale <= 1f || scaleDetector.isInProgress) return false
            tx -= dx
            ty -= dy
            applyTransform()
            return true
        }
    })

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        gestures.onTouchEvent(event)
        return true
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (changed) applyTransform()
    }

    /** Zoom ke [target] dengan titik fokus layar ([fx],[fy]) tetap di tempatnya. */
    fun zoomTo(target: Float, fx: Float, fy: Float) {
        val s2 = target.coerceIn(1f, maxScale)
        val cx = width / 2f
        val cy = height / 2f
        tx = (fx - cx) - ((fx - cx) - tx) * s2 / scale
        ty = (fy - cy) - ((fy - cy) - ty) * s2 / scale
        scale = s2
        applyTransform()
    }

    /** Ketuk dua kali pada foto: perbesar ke 2.5x di titik itu, atau kembali ke layar penuh (fit). */
    fun toggleZoom(fx: Float, fy: Float) {
        if (scale > 1.05f) resetZoom() else zoomTo(2.5f, fx, fy)
    }

    fun resetZoom() {
        scale = 1f
        tx = 0f
        ty = 0f
        applyTransform()
    }

    private fun applyTransform() {
        val v = content ?: return
        val maxX = ((v.width * scale) - width).coerceAtLeast(0f) / 2f
        val maxY = ((v.height * scale) - height).coerceAtLeast(0f) / 2f
        tx = tx.coerceIn(-maxX, maxX)
        ty = ty.coerceIn(-maxY, maxY)
        if (scale <= 1f) { tx = 0f; ty = 0f }
        v.pivotX = v.width / 2f
        v.pivotY = v.height / 2f
        v.scaleX = scale
        v.scaleY = scale
        v.translationX = tx
        v.translationY = ty
        onZoomChanged?.invoke(scale)
    }

    /** Tangkapan layar area media saat ini (termasuk zoom/geser). null bila ukuran 0. */
    fun snapshot(): Bitmap? {
        if (width <= 0 || height <= 0) return null
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        draw(Canvas(bmp))
        return bmp
    }

    @Suppress("unused")
    private fun nearlyEqual(a: Float, b: Float) = abs(a - b) < 0.001f
}
