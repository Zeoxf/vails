package com.vails.core.viewer

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.provider.Settings
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.animation.DecelerateInterpolator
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
    var onLongPress: (() -> Unit)? = null
    /** startX, startY, geser total x, geser total y; hanya saat tidak di-zoom. */
    var onSwipe: ((Float, Float, Float, Float) -> Unit)? = null
    var onSwipeEnd: ((Boolean) -> Unit)? = null
    var onZoomChanged: ((Float) -> Unit)? = null

    var scale = 1f
        private set
    private var tx = 0f
    private var ty = 0f

    /** Kaca pembesar: selama aktif, satu jari menggeser lensa (bukan zoom/geser). */
    var loupe = false
        set(value) { field = value; lensOn = false; invalidate() }
    private var lensOn = false
    private var lensX = 0f
    private var lensY = 0f
    private val lensPath = android.graphics.Path()
    private val lensRing = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
        color = android.graphics.Color.WHITE
        strokeWidth = 2f * resources.displayMetrics.density
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (!loupe) return super.dispatchTouchEvent(e)
        parent?.requestDisallowInterceptTouchEvent(true)
        lensX = e.x
        lensY = e.y
        lensOn = e.actionMasked != MotionEvent.ACTION_UP && e.actionMasked != MotionEvent.ACTION_CANCEL
        invalidate()
        return true
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (!loupe || !lensOn) return
        val r = 72f * resources.displayMetrics.density
        val cy = if (lensY > r * 2.2f) lensY - r * 1.4f else lensY + r * 1.4f
        lensPath.reset()
        lensPath.addCircle(lensX, cy, r, android.graphics.Path.Direction.CW)
        val save = canvas.save()
        canvas.clipPath(lensPath)
        canvas.drawColor(android.graphics.Color.BLACK)
        canvas.translate(lensX, cy)
        canvas.scale(2.5f, 2.5f)
        canvas.translate(-lensX, -lensY)
        super.dispatchDraw(canvas)
        canvas.restoreToCount(save)
        canvas.drawCircle(lensX, cy, r, lensRing)
    }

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

        override fun onLongPress(e: MotionEvent) {
            if (!scaleDetector.isInProgress) onLongPress?.invoke()
        }

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            onSingleTap?.invoke()
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            onDoubleTap?.invoke(Zone.of(e.x, width), e.x, e.y)
            return true
        }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (scaleDetector.isInProgress) return false
            if (scale <= 1f) {
                if (e1 != null && e2.pointerCount == 1) onSwipe?.invoke(e1.x, e1.y, e2.x - e1.x, e2.y - e1.y)
                return true
            }
            tx -= dx
            ty -= dy
            applyTransform()
            return true
        }
    })

    private var resetAnim: ValueAnimator? = null

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) resetAnim?.cancel()
        when (event.actionMasked) {
            MotionEvent.ACTION_UP -> onSwipeEnd?.invoke(true)
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> onSwipeEnd?.invoke(false)
        }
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
        resetAnim?.cancel()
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
        if (scale > 1.05f) animateReset() else zoomTo(2.5f, fx, fy)
    }

    /**
     * Kembali ke fit dengan animasi (default 220ms, decelerate). Mengikuti ANIMATOR_DURATION_SCALE:
     * bila 0, langsung. Sentuhan baru membatalkan animasi.
     */
    fun animateReset(durationMs: Long = 220L) {
        resetAnim?.cancel()
        if (scale <= 1.001f && tx == 0f && ty == 0f) { resetZoom(); return }
        val factor = try {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        } catch (e: Exception) { 1f }
        if (factor <= 0f || durationMs <= 0L) { resetZoom(); return }
        val s0 = scale
        val x0 = tx
        val y0 = ty
        resetAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val f = it.animatedFraction
                scale = s0 + (1f - s0) * f
                tx = x0 * (1f - f)
                ty = y0 * (1f - f)
                applyTransform()
            }
            start()
        }
    }

    /** Area konten yang terlihat, dinormalisasi 0..1 terhadap ukuran wadah. */
    fun visibleRectNorm(): android.graphics.RectF {
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        val l = 0.5f - tx / (scale * w) - 0.5f / scale
        val t = 0.5f - ty / (scale * h) - 0.5f / scale
        return android.graphics.RectF(l, t, l + 1f / scale, t + 1f / scale)
    }

    /** Pusatkan layar pada titik konten ternormalisasi ([fx],[fy]) (dipakai radar). */
    fun centerOn(fx: Float, fy: Float) {
        tx = (0.5f - fx) * width * scale
        ty = (0.5f - fy) * height * scale
        applyTransform()
    }

    fun resetZoom() {
        loupe = false
        resetAnim?.cancel()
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
