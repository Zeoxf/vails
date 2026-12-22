package com.vails.features.editor

import android.graphics.*

/** Lapisan overlay (opasitas + mask) yang dipakai bersama oleh preview, ekspor foto, dan render video. */
object OverlayLayer {
    /**
     * Multiply/Screen diratakan di atas putih/hitam (warna netralnya), sehingga area tembus pandang
     * tidak mengubah dasar. PorterDuff.MULTIPLY ikut mengalikan alpha, jadi lapisannya harus pekat.
     */
    fun neutral(blend: String): Int? = when (blend) { "multiply" -> Color.WHITE; "screen" -> Color.BLACK; else -> null }

    fun build(top: Bitmap, width: Int, height: Int, blend: String, mask: String, opacity: Float): Bitmap {
        val w = width.toFloat(); val h = height.toFloat()
        val layer = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(layer)
        c.drawBitmap(top, null, RectF(0f, 0f, w, h),
            Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = (opacity * 255).toInt().coerceIn(0, 255) })
        val shader = when (mask) {
            "circle" -> RadialGradient(w / 2f, h / 2f, minOf(w, h) / 2f, intArrayOf(-1, -1, 0), floatArrayOf(0f, .7f, 1f), Shader.TileMode.CLAMP)
            "left" -> LinearGradient(0f, 0f, w, 0f, -1, 0, Shader.TileMode.CLAMP)
            "top" -> LinearGradient(0f, 0f, 0f, h, -1, 0, Shader.TileMode.CLAMP)
            else -> null
        }
        if (shader != null) c.drawRect(0f, 0f, w, h, Paint().apply {
            this.shader = shader
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        })
        // DST_OVER: warna netral diletakkan di belakang isi lapisan.
        neutral(blend)?.let { c.drawColor(it, PorterDuff.Mode.DST_OVER) }
        return layer
    }
}
