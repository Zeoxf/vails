package com.vails.core.theme

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import com.vails.contract.GradientSpec

/**
 * Kubah header setengah lingkaran (rasio 2:1), digambar di koordinat logis 360×180 lalu diskalakan ke bounds:
 * cincin luar bergradien → permukaan dalam bergradien → gambar opsional (centerCrop, terpotong ke kubah) → kilau tipis.
 * Padanan visual `bg_dome_header.xml`, tetapi seluruh warna berasal dari tema.
 */
class DomeDrawable(
    ring: GradientSpec,
    surface: GradientSpec,
    private val highlightColor: Int,
    private val image: Bitmap?,
) : Drawable() {

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
        color = highlightColor
    }
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { alpha = 0x90 }

    private val outer = Path().apply { addArc(RectF(0f, 0f, 360f, 360f), 180f, 180f); close() }
    private val inner = Path().apply { addArc(RectF(15f, 15f, 345f, 345f), 180f, 180f); close() }
    private val glow = Path().apply { addArc(RectF(34f, 34f, 326f, 326f), 180f, 180f) }

    private val ringShader: Shader = shaderFor(ring, RectF(0f, 0f, 360f, 180f))
    private val surfaceShader: Shader = shaderFor(surface, RectF(15f, 15f, 345f, 180f))

    private val imgDst = RectF(15f, 15f, 345f, 180f)
    private val imgSrc = Rect()

    init {
        if (image != null) {
            val w = image.width
            val h = image.height
            val targetAspect = imgDst.width() / imgDst.height()
            if (w.toFloat() / h > targetAspect) {
                val sw = (h * targetAspect).toInt().coerceAtLeast(1)
                val l = (w - sw) / 2
                imgSrc.set(l, 0, l + sw, h)
            } else {
                val sh = (w / targetAspect).toInt().coerceAtLeast(1)
                val t = (h - sh) / 2
                imgSrc.set(0, t, w, t + sh)
            }
        }
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val save = canvas.save()
        canvas.translate(b.left.toFloat(), b.top.toFloat())
        canvas.scale(b.width() / 360f, b.height() / 180f)

        fill.shader = ringShader
        canvas.drawPath(outer, fill)

        fill.shader = surfaceShader
        canvas.drawPath(inner, fill)

        if (image != null) {
            val s2 = canvas.save()
            canvas.clipPath(inner)
            canvas.drawBitmap(image, imgSrc, imgDst, bitmapPaint)
            canvas.restoreToCount(s2)
        }

        canvas.drawPath(glow, stroke)
        canvas.restoreToCount(save)
    }

    override fun setAlpha(alpha: Int) {
        fill.alpha = alpha
        stroke.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fill.colorFilter = colorFilter
        stroke.colorFilter = colorFilter
        invalidateSelf()
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    companion object {
        /** Titik awal/akhir gradien sesuai sudut (kelipatan 45; konvensi sama dengan android:angle). */
        fun shaderFor(g: GradientSpec, r: RectF): Shader {
            val cx = r.centerX()
            val cy = r.centerY()
            val pts: FloatArray = when (g.angle) {
                0 -> floatArrayOf(r.left, cy, r.right, cy)
                45 -> floatArrayOf(r.left, r.bottom, r.right, r.top)
                90 -> floatArrayOf(cx, r.bottom, cx, r.top)
                135 -> floatArrayOf(r.right, r.bottom, r.left, r.top)
                180 -> floatArrayOf(r.right, cy, r.left, cy)
                225 -> floatArrayOf(r.right, r.top, r.left, r.bottom)
                270 -> floatArrayOf(cx, r.top, cx, r.bottom)
                else -> floatArrayOf(r.left, r.top, r.right, r.bottom) // 315
            }
            val colors = if (g.colors.size == 1) intArrayOf(g.colors[0], g.colors[0]) else g.colors.toIntArray()
            return LinearGradient(pts[0], pts[1], pts[2], pts[3], colors, null, Shader.TileMode.CLAMP)
        }
    }
}
