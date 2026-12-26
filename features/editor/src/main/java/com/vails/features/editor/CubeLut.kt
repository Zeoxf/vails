package com.vails.features.editor

/** LUT 3D format .cube (domain 0..1), interpolasi trilinear. */
class CubeLut private constructor(private val n: Int, private val data: FloatArray) {
    fun apply(argb: Int): Int {
        val p = FloatArray(3) { ((argb shr (16 - 8 * it)) and 255) / 255f * (n - 1) }
        val base = IntArray(3) { p[it].toInt().coerceAtMost(n - 2) }
        var r = 0f; var g = 0f; var b = 0f
        for (corner in 0..7) {
            var w = 1f
            var index = 0
            var stride = 1
            for (axis in 0..2) {
                val hi = (corner shr axis) and 1
                val f = p[axis] - base[axis]
                w *= if (hi == 1) f else 1 - f
                index += (base[axis] + hi) * stride
                stride *= n
            }
            r += w * data[index * 3]; g += w * data[index * 3 + 1]; b += w * data[index * 3 + 2]
        }
        fun c(v: Float) = (v * 255 + .5f).toInt().coerceIn(0, 255)
        return (argb and -0x1000000) or (c(r) shl 16) or (c(g) shl 8) or c(b)
    }

    companion object {
        fun parse(text: String): CubeLut {
            var n = 0
            val values = ArrayList<Float>()
            text.lineSequence().map { it.trim() }.forEach { line ->
                val parts = line.split(Regex("\\s+"))
                if (parts[0] == "LUT_3D_SIZE") n = parts[1].toInt()
                else if (parts.size == 3 && parts[0].toFloatOrNull() != null) parts.forEach { values.add(it.toFloat()) }
            }
            require(n in 2..65 && values.size == n * n * n * 3) { "LUT tidak valid" }
            return CubeLut(n, values.toFloatArray())
        }
    }
}
