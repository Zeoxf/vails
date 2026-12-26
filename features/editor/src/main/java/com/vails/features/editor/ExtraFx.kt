package com.vails.features.editor

import java.util.Locale
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt

/** Efek tambahan. Tiap efek punya rumus preview dan filter FFmpeg yang setara; kekuatan = campuran. */
object ExtraFx {
    /** Ekspresi FFmpeg (variabel `val`) dan fungsi Kotlin yang sama. */
    private class Curve(val expr: String, val f: (Int) -> Double)
    private class Def(val id: String, val label: String, val category: EffectCategory,
                      val curves: List<Curve>? = null, val matrix: FloatArray? = null)

    private fun all(id: String, label: String, c: EffectCategory, expr: String, f: (Int) -> Double) =
        Def(id, label, c, List(3) { Curve(expr, f) })
    private fun rgb(id: String, label: String, r: Float, g: Float, b: Float) = Def(id, label, EffectCategory.COLOR,
        listOf(r, g, b).map { k -> Curve("val*$k") { it * k.toDouble() } })
    private fun mix(id: String, label: String, c: EffectCategory, vararg m: Float) = Def(id, label, c, matrix = m)

    private val defs = listOf(
        all("invert", "Invert", EffectCategory.STYLIZE, "255-val") { 255.0 - it },
        all("poster", "Posterize", EffectCategory.STYLIZE, "floor(val/64)*85") { floor(it / 64.0) * 85 },
        all("solar", "Solarize", EffectCategory.STYLIZE, "if(gt(val,128),255-val,val)") { if (it > 128) 255.0 - it else it.toDouble() },
        all("threshold", "Threshold", EffectCategory.STYLIZE, "if(gt(val,127),255,0)") { if (it > 127) 255.0 else 0.0 },
        all("matte", "Matte", EffectCategory.FILM, "30+val*0.8") { 30 + it * .8 },
        all("punch", "Kontras Tegas", EffectCategory.BASIC, "(val-128)*1.4+128") { (it - 128) * 1.4 + 128 },
        all("highkey", "High Key", EffectCategory.LIGHT, "255*pow(val/255,0.7)") { 255 * (it / 255.0).pow(.7) },
        all("lowkey", "Low Key", EffectCategory.LIGHT, "255*pow(val/255,1.5)") { 255 * (it / 255.0).pow(1.5) },
        rgb("warm", "Hangat", 1.12f, 1.02f, .85f),
        rgb("cool", "Sejuk", .85f, 1f, 1.15f),
        mix("cinema", "Cinematic", EffectCategory.FILM, 1.2f, 0f, -.1f, 0f, 1f, 0f, -.1f, .1f, .9f),
        mix("swaprb", "Tukar Merah Biru", EffectCategory.COLOR, 0f, 0f, 1f, 0f, 1f, 0f, 1f, 0f, 0f),
        mix("techni", "Technicolor", EffectCategory.FILM, 1.5f, -.3f, -.2f, -.2f, 1.4f, -.2f, -.2f, -.3f, 1.5f),
        mix("night", "Night Vision", EffectCategory.STYLIZE, .1f, .1f, 0f, .3f, .7f, .1f, .1f, .1f, 0f),
        mix("noir", "Noir", EffectCategory.FILM, .4f, .6f, .1f, .4f, .6f, .1f, .4f, .6f, .1f),
        Def("mirrorh", "Cermin Kiri", EffectCategory.DISTORTION),
        Def("mirrorv", "Cermin Atas", EffectCategory.DISTORTION),
        Def("fliph", "Balik Horizontal", EffectCategory.DISTORTION),
        Def("flipv", "Balik Vertikal", EffectCategory.DISTORTION),
        Def("scanline", "Scanlines", EffectCategory.TEXTURE),
    ).associateBy { it.id }

    val TYPES: Map<String, String> = defs.mapValues { it.value.label }
    fun category(id: String) = defs.getValue(id).category
    private fun line(shortSide: Int) = (shortSide / 240f).roundToInt().coerceAtLeast(1)

    /** Filter pada kekuatan penuh, dalam RGB planar. */
    fun ffmpeg(id: String, shortSide: Int): String? {
        val d = defs[id] ?: return null
        val filter = d.curves?.let { c -> "lutrgb=r='${c[0].expr}':g='${c[1].expr}':b='${c[2].expr}'" }
            ?: d.matrix?.let { m ->
                val keys = listOf("rr", "rg", "rb", "gr", "gg", "gb", "br", "bg", "bb")
                "colorchannelmixer=" + keys.indices.joinToString(":") { "${keys[it]}=${String.format(Locale.US, "%.3f", m[it])}" }
            }
            ?: when (id) {
                "mirrorh" -> geq("if(lt(X,W/2),X,W-1-X)", "Y")
                "mirrorv" -> geq("X", "if(lt(Y,H/2),Y,H-1-Y)")
                "fliph" -> geq("W-1-X", "Y")
                "flipv" -> geq("X", "H-1-Y")
                else -> "geq=" + listOf("r", "g", "b").joinToString(":") { "$it='$it(X,Y)*if(mod(floor(Y/${line(shortSide)}),2),0.5,1)'" }
            }
        return "format=gbrp,$filter"
    }
    private fun geq(x: String, y: String) = "geq=" + listOf("r", "g", "b").joinToString(":") { "$it='$it($x,$y)'" }

    fun apply(id: String, px: IntArray, w: Int, h: Int, amount: Float) {
        val d = defs[id] ?: return
        if (amount <= .001f) return
        val src = px.copyOf()
        val luts = d.curves?.map { c -> IntArray(256) { c.f(it).coerceIn(0.0, 255.0).toInt() } }
        val m = d.matrix
        val step = line(minOf(w, h))
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            val p = src[i]
            var r = p shr 16 and 255; var g = p shr 8 and 255; var b = p and 255
            if (luts != null) { r = luts[0][r]; g = luts[1][g]; b = luts[2][b] }
            else if (m != null) {
                // Seperti colorchannelmixer: tiap suku dibulatkan lalu dijumlah.
                fun row(k: Int) = ((m[k] * r).roundToInt() + (m[k + 1] * g).roundToInt() + (m[k + 2] * b).roundToInt()).coerceIn(0, 255)
                val nr = row(0); val ng = row(3); b = row(6); r = nr; g = ng
            } else if (id == "scanline") {
                if (y / step % 2 == 1) { r /= 2; g /= 2; b /= 2 }
            } else {
                val sx = when (id) { "mirrorh" -> if (x < w / 2f) x else w - 1 - x; "fliph" -> w - 1 - x; else -> x }
                val sy = when (id) { "mirrorv" -> if (y < h / 2f) y else h - 1 - y; "flipv" -> h - 1 - y; else -> y }
                val q = src[sy * w + sx]
                r = q shr 16 and 255; g = q shr 8 and 255; b = q and 255
            }
            fun blend(from: Int, to: Int) = (from + (to - from) * amount).roundToInt()
            px[i] = (p and 0xff000000.toInt()) or (blend(p shr 16 and 255, r) shl 16) or (blend(p shr 8 and 255, g) shl 8) or blend(p and 255, b)
        }
    }
}
