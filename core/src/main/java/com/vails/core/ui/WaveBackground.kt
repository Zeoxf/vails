package com.vails.core.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable

/** Gelombang tipis di bagian bawah layar; path dibuat ulang hanya saat ukuran berubah. */
class WaveBackground(private val first: Int, private val last: Int) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var waves = emptyList<Pair<Path, Int>>()

    override fun onBoundsChange(bounds: Rect) {
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        fun wave(a: Float, b: Float, c: Float, end: Float) = Path().apply {
            moveTo(0f, h * a)
            cubicTo(w * 0.3f, h * b, w * 0.6f, h * c, w, h * end)
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }
        waves = listOf(
            wave(0.84f, 0.80f, 0.98f, 0.76f) to first,
            wave(0.90f, 0.99f, 0.82f, 0.86f) to last,
            wave(0.95f, 0.88f, 1.0f, 0.93f) to first,
        )
    }

    override fun draw(canvas: Canvas) {
        for ((path, color) in waves) {
            paint.color = color
            paint.alpha = 26
            canvas.drawPath(path, paint)
        }
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
