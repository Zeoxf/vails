package com.vails.features.converter.exec

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint

/** Redaksi, crop, rotate, watermark. Area dalam persen "x,y,w,h" dari foto tegak. */
object PhotoBake {
    fun areas(spec: String?): List<IntArray>? = spec.orEmpty().split(';').filter { it.isNotBlank() }.map { part ->
        val v = part.split(',').mapNotNull { it.trim().toIntOrNull() }
        if (v.size != 4 || v[0] !in 0..99 || v[1] !in 0..99 || v[2] !in 1..100 || v[3] !in 1..100) return null
        v.toIntArray()
    }

    // Tepi dibulatkan keluar agar redaksi tidak menyisakan piksel.
    private fun box(a: IntArray, w: Int, h: Int) = intArrayOf(
        a[0] * w / 100, a[1] * h / 100,
        minOf(w, ((a[0] + a[2]) * w + 99) / 100), minOf(h, ((a[1] + a[3]) * h + 99) / 100))

    fun apply(src: Bitmap, p: Map<String, String>): Bitmap {
        val redact = areas(p["redact"]) ?: throw EngineFailure("Area redaksi tidak valid")
        val crop = areas(p["crop"]) ?: throw EngineFailure("Area crop tidak valid")
        var bmp = src.copy(Bitmap.Config.ARGB_8888, true) ?: throw EngineFailure("Memori kurang")
        val black = Paint().apply { color = Color.BLACK }
        redact.forEach { a ->
            val r = box(a, bmp.width, bmp.height)
            Canvas(bmp).drawRect(r[0].toFloat(), r[1].toFloat(), r[2].toFloat(), r[3].toFloat(), black)
        }
        crop.firstOrNull()?.let { a ->
            val r = box(a, bmp.width, bmp.height)
            bmp = Bitmap.createBitmap(bmp, r[0], r[1], (r[2] - r[0]).coerceAtLeast(1), (r[3] - r[1]).coerceAtLeast(1))
        }
        val deg = p["rotate"]?.toFloatOrNull() ?: 0f
        if (deg != 0f) bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(deg) }, true)
        p["watermark"]?.takeIf { it.isNotBlank() }?.let { text ->
            if (!bmp.isMutable) bmp = bmp.copy(Bitmap.Config.ARGB_8888, true)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE; alpha = 190; textAlign = Paint.Align.RIGHT
                textSize = bmp.width / 24f; setShadowLayer(4f, 1f, 1f, Color.BLACK)
            }
            Canvas(bmp).drawText(text, bmp.width - paint.textSize / 2, bmp.height - paint.textSize / 2, paint)
        }
        return bmp
    }
}
