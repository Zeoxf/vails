package com.vails.features.editor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint

/** Satu lapisan teks. Bitmap yang sama dipakai preview, ekspor foto, dan render video. */
object TextLayer {
    private const val REF = 1080

    /** Satu PNG yang ditempel saat render; posisi dan lebar relatif terhadap bingkai. */
    data class Stamp(val path: String, val fraction: Float, val x: Float, val y: Float, val startMs: Long = 0, val endMs: Long = 0)

    /** Cap untuk render yang sedang berjalan, urut dari bawah ke atas. */
    @Volatile var export: List<Stamp> = emptyList()

    fun bitmap(state: EditState): Bitmap {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = state.textColor
            textSize = state.textSize * REF
            isFakeBoldText = true
            setShadowLayer(textSize / 10, 0f, textSize / 20, 0xCC000000.toInt())
        }
        val pad = (paint.textSize / 5).toInt()
        val max = REF * 9 / 10
        val wanted = state.text.split("\n").maxOf { Layout.getDesiredWidth(it, paint) }
        val width = (wanted.toInt() + 1).coerceIn(1, max)
        val layout = StaticLayout.Builder.obtain(state.text, 0, state.text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER).build()
        val out = Bitmap.createBitmap(width + pad * 2, layout.height + pad * 2, Bitmap.Config.ARGB_8888)
        Canvas(out).apply { translate(pad.toFloat(), pad.toFloat()); layout.draw(this) }
        return out
    }

    fun fraction(bitmap: Bitmap) = bitmap.width.toFloat() / REF

    /** Letak teks di dalam bingkai berukuran [w] x [h]; titik pusatnya textX/textY. */
    fun place(bitmap: Bitmap, state: EditState, w: Float, h: Float): RectF {
        val tw = w * fraction(bitmap)
        val th = tw * bitmap.height / bitmap.width
        val x = w * state.textX - tw / 2
        val y = h * state.textY - th / 2
        return RectF(x, y, x + tw, y + th)
    }

    fun draw(target: Bitmap, state: EditState) {
        val text = bitmap(state)
        Canvas(target).drawBitmap(text, null, place(text, state, target.width.toFloat(), target.height.toFloat()),
            Paint(Paint.FILTER_BITMAP_FLAG))
    }
}
