package com.vails.core.viewer.glass

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Kontras teks pada kaca (Floating Glass Stage §9): bila rasio WCAG < 4,5:1, alfa fill dinaikkan otomatis.
 * Kotlin murni (tanpa API Android) supaya mudah diuji.
 */
object GlassContrast {
    const val MIN_RATIO = 4.5
    private const val STEP = 0x08

    fun luminance(color: Int): Double {
        fun ch(v: Int): Double {
            val s = v / 255.0
            return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * ch((color shr 16) and 0xFF) + 0.7152 * ch((color shr 8) and 0xFF) + 0.0722 * ch(color and 0xFF)
    }

    fun ratio(a: Int, b: Int): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    /** [fill] dengan [alpha] (0..255) di atas [backdrop] → warna opak hasil campur. */
    fun blend(fill: Int, alpha: Int, backdrop: Int): Int {
        val a = alpha.coerceIn(0, 255) / 255.0
        fun mix(shift: Int): Int {
            val f = (fill shr shift) and 0xFF
            val b = (backdrop shr shift) and 0xFF
            return (f * a + b * (1 - a)).toInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    }

    /**
     * Alfa terkecil ≥ [alpha] yang menjaga kontras [text] terhadap [fill] ≥ 4,5:1 pada latar terburuk
     * (putih untuk teks terang, hitam untuk teks gelap). Hasil maksimal 255.
     */
    fun safeAlpha(alpha: Int, text: Int, fill: Int): Int {
        val worst = if (luminance(text) >= luminance(fill)) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        var a = alpha.coerceIn(0, 255)
        while (a < 255 && ratio(text, blend(fill, a, worst)) < MIN_RATIO) a += STEP
        return min(a, 255)
    }
}
