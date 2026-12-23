package com.vails.features.editor

import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Satu efek di stack. [amount] 0..1; [keys] (bila ada) menggantikannya sepanjang waktu. */
data class Fx(val type: String, val amount: Float = .5f, val on: Boolean = true, val keys: List<Keyframe> = emptyList()) {
    fun amountAt(t: Long) = EditState(exposure = amount, exposureKeys = keys).exposureAt(t).coerceIn(0f, 1f)
    val label get() = FxStack.TYPES[type] ?: type
}

/** Operasi stack; urutan daftar = urutan render di preview dan ekspor. */
object FxStack {
    const val BLUR = "blur"
    const val SHARPEN = "sharpen"
    const val MAX = 8
    val TYPES = linkedMapOf(BLUR to "Gaussian Blur", SHARPEN to "Sharpen")

    /** Sigma relatif terhadap sisi pendek agar preview kecil dan ekspor besar tampak sama. */
    fun sigma(amount: Float, shortSide: Int) = amount * .02f * shortSide
    fun unsharp(amount: Float) = amount * 2f

    fun add(s: EditState, type: String) = if (s.fx.size >= MAX || type !in TYPES) s else s.copy(fx = s.fx + Fx(type))
    fun remove(s: EditState, i: Int) = s.copy(fx = s.fx.filterIndexed { n, _ -> n != i })
    fun replace(s: EditState, i: Int, next: Fx) = s.copy(fx = s.fx.mapIndexed { n, f -> if (n == i) next else f })
    fun duplicate(s: EditState, i: Int) =
        if (s.fx.size >= MAX || i !in s.fx.indices) s else s.copy(fx = s.fx.toMutableList().also { it.add(i + 1, it[i]) })

    fun move(s: EditState, i: Int, by: Int): EditState {
        val to = i + by
        if (i !in s.fx.indices || to !in s.fx.indices) return s
        return s.copy(fx = s.fx.toMutableList().also { it.add(to, it.removeAt(i)) })
    }
}

/** Kernel piksel ARGB murni, tanpa Android, agar bisa diuji. */
object PixelFx {
    /** Tiga box blur berurutan mendekati Gaussian. */
    fun blur(px: IntArray, w: Int, h: Int, sigma: Float) {
        val r = ((sqrt(1f + 4f * sigma * sigma) - 1f) / 2f).roundToInt()
        if (r < 1) return
        val tmp = IntArray(px.size)
        repeat(3) {
            box(px, tmp, h, w, w, 1, r)
            box(tmp, px, w, h, 1, w, r)
        }
    }

    private fun box(src: IntArray, dst: IntArray, lines: Int, length: Int, lineStep: Int, step: Int, r: Int) {
        val size = 2 * r + 1
        for (line in 0 until lines) {
            val start = line * lineStep
            fun at(i: Int) = src[start + i.coerceIn(0, length - 1) * step]
            var a = 0; var red = 0; var g = 0; var b = 0
            for (i in -r..r) { val p = at(i); a += p ushr 24; red += p shr 16 and 255; g += p shr 8 and 255; b += p and 255 }
            for (i in 0 until length) {
                dst[start + i * step] = (a / size shl 24) or (red / size shl 16) or (g / size shl 8) or (b / size)
                val add = at(i + r + 1); val drop = at(i - r)
                a += (add ushr 24) - (drop ushr 24)
                red += (add shr 16 and 255) - (drop shr 16 and 255)
                g += (add shr 8 and 255) - (drop shr 8 and 255)
                b += (add and 255) - (drop and 255)
            }
        }
    }

    /** Unsharp mask 5x5 pada luma, padanan `unsharp=5:5:k` FFmpeg. */
    fun sharpen(px: IntArray, w: Int, h: Int, k: Float) {
        if (k <= 0f) return
        val y = IntArray(px.size) { val p = px[it]; (54 * (p shr 16 and 255) + 183 * (p shr 8 and 255) + 19 * (p and 255)) shr 8 }
        val weights = intArrayOf(1, 4, 6, 4, 1)
        val across = IntArray(px.size)
        for (row in 0 until h) for (col in 0 until w) {
            var sum = 0
            for (n in -2..2) sum += weights[n + 2] * y[row * w + (col + n).coerceIn(0, w - 1)]
            across[row * w + col] = sum
        }
        for (row in 0 until h) for (col in 0 until w) {
            var sum = 0
            for (n in -2..2) sum += weights[n + 2] * across[(row + n).coerceIn(0, h - 1) * w + col]
            val i = row * w + col
            val d = ((y[i] - sum / 256f) * k).roundToInt()
            val p = px[i]
            fun c(shift: Int) = ((p shr shift and 255) + d).coerceIn(0, 255) shl shift
            px[i] = (p and 0xFF000000.toInt()) or c(16) or c(8) or c(0)
        }
    }
}
