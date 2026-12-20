package com.vails.core.viewer.stage

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Warna dominan sampul untuk ambient glow (Floating Glass Stage §4.3): rata-rata berbobot saturasi dari sampel 16×16.
 * Kotlin murni (tanpa API Android) supaya mudah diuji.
 */
object CoverColor {
    const val SAMPLE = 16

    /** [pixels] ARGB. Mengembalikan warna RGB opak, atau null bila tidak ada piksel yang berarti (kosong/transparan). */
    fun dominant(pixels: IntArray): Int? {
        var sw = 0.0
        var sr = 0.0
        var sg = 0.0
        var sb = 0.0
        for (p in pixels) {
            val a = p ushr 24
            if (a < 32) continue
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val mx = max(r, max(g, b))
            val mn = min(r, min(g, b))
            if (mx == 0) continue
            val sat = (mx - mn).toDouble() / mx
            val v = mx / 255.0
            // kuadrat saturasi: warna pekat menang atas latar abu-abu; 0.02 agar sampul grayscale tetap punya hasil
            val w = (sat * sat + 0.02) * (0.3 + v) * (a / 255.0)
            sw += w; sr += r * w; sg += g * w; sb += b * w
        }
        if (sw <= 0.0) return null
        var r = (sr / sw).roundToInt().coerceIn(0, 255)
        var g = (sg / sw).roundToInt().coerceIn(0, 255)
        var b = (sb / sw).roundToInt().coerceIn(0, 255)
        // glow harus terlihat di atas latar gelap: warna terlalu gelap dicampur putih
        val lum = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0
        if (lum < 0.25) {
            val k = 0.35
            r = (r + (255 - r) * k).roundToInt()
            g = (g + (255 - g) * k).roundToInt()
            b = (b + (255 - b) * k).roundToInt()
        }
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}
