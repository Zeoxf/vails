package com.vails.features.editor

import java.util.Locale
import kotlin.math.*

/**
 * Efek yang bergerak menurut waktu. FFmpeg memakai T (waktu keluaran); preview menerima waktu yang
 * sama lewat values["t"]. Keduanya digeser 1 detik agar laju tetap berpengaruh pada bingkai pertama.
 */
internal object TimeFx {
    val IDS = setOf("flicker", "shake", "blockglitch", "scantear", "signalloss", "vhs", "dust", "filmburn", "heathaze", "turbulence")
    private fun n(v: Double) = String.format(Locale.US, "%.6f", v)
    private fun rnd(e: String) = "mod(sin(($e)*12.9898)*43758.5453,1)"
    private fun rnd(v: Double) = (sin(v * 12.9898) * 43758.5453).mod(1.0)
    private fun cell(fraction: Double) = "max(2,floor(${n(fraction)}*min(W,H)+0.501))"
    private fun cell(fraction: Double, short: Int) = max(2.0, floor(fraction * short + .501))
    private fun geq(c: (Int, String) -> String) =
        "geq=interpolation=nearest:" + "rgb".mapIndexed { i, p -> "$p='${c(i, p.toString())}'" }.joinToString(":")
    private fun at(p: String, x: String, y: String) = "$p(clip($x,0,W-1),clip($y,0,H-1))"

    fun ffmpeg(id: String, l: ProFx.Look): String {
        fun frame(rate: Double) = "floor((T+1)*${n(rate)}+0.001)"
        return when (id) {
            "flicker" -> geq { _, p -> "$p(X,Y)*(1-${n(l["power"] * .6)}*${rnd(frame(l["rate"]))})" }
            "shake" -> frame(l["rate"]).let { f -> geq { _, p ->
                val a = "${n(l["power"] * .08)}*min(W,H)"
                at(p, "X+floor((${rnd("$f+1")}-0.5)*$a+0.5)", "Y+floor((${rnd("$f+57")}-0.5)*$a+0.5)")
            } }
            "blockglitch" -> frame(l["rate"]).let { f -> geq { _, p ->
                val s = cell(l["size"]); val row = "floor(Y/$s)"
                val hit = "lt(${rnd("floor(X/$s)*7+$row*131+$f*17")},${n(l["power"] * .5)})"
                at(p, "X+if($hit,floor((${rnd("$row+$f")}-0.5)*4*$s),0)", "Y")
            } }
            "scantear" -> frame(l["rate"]).let { f -> geq { _, p ->
                val band = "floor(Y*${l["bands"].toInt()}/H)"
                at(p, "X+if(lt(${rnd("$band+$f*13")},0.4),floor((${rnd("$band*3+$f")}-0.5)*${n(l["power"] * .2)}*W+0.5),0)", "Y")
            } }
            "signalloss" -> frame(l["rate"]).let { f -> geq { _, p ->
                val s = cell(1.0 / 60); val row = "floor(Y/$s)"
                "if(lt(${rnd("$row+$f*29")},${n(l["power"] * .5)}),255*${rnd("floor(X/$s)+$row*53+$f")},$p(X,Y))"
            } }
            "vhs" -> frame(12.0).let { f -> geq { c, p ->
                val s = cell(1.0 / 120); val row = "floor(Y/$s)"
                val jitter = "floor((${rnd("$row+$f*5")}-0.5)*${n(l["jitter"] * .02)}*W+0.5)"
                val chroma = "${c - 1}*floor(${n(l["shift"] * .03)}*W+0.5)"
                "clip(${at(p, "X+$jitter+$chroma", "Y")}+(${rnd("floor(X/$s)+$row*311+$f*7")}-0.5)*${n(l["noise"] * 120)},0,255)"
            } }
            "dust" -> frame(12.0).let { f -> geq { _, p ->
                val s = cell(1.0 / 80); val d = n(l["density"] * .02)
                "if(lt(${rnd("floor(X/$s)+floor(Y/$s)*211+$f*97")},$d),255,if(lt(${rnd("floor(X/2)*5+$f*3")},$d),($p(X,Y)+255)/2,$p(X,Y)))"
            } }
            "filmburn" -> frame(8.0).let { f -> geq { c, p ->
                "st(0,clip(1-hypot(X-W*${n(l["x"])},Y-H*${n(l["y"])})/(${n(l["size"])}*max(W,H)),0,1)*(0.5+0.5*${rnd(f)}));" +
                    "$p(X,Y)+(255-$p(X,Y))*ld(0)*${l.color("color")[c]}/255"
            } }
            "heathaze" -> geq { _, p ->
                at(p, "floor(X+${n(l["power"] * .02)}*min(W,H)*sin(Y/(0.04*min(W,H))+(T+1)*${n(l["speed"])})+0.5)", "Y")
            }
            else -> geq { _, p ->
                val a = "${n(l["power"] * .04)}*min(W,H)"; val len = "(${n(l["scale"])}*min(W,H))"; val ph = "(T+1)*${n(l["speed"])}"
                at(p, "floor(X+$a*sin(2*PI*Y/$len+$ph)*cos(2*PI*X/($len*1.7))+0.5)", "floor(Y+$a*sin(2*PI*X/($len*1.3)-$ph)+0.5)")
            }
        }
    }

    fun pixel(id: String, l: ProFx.Look, src: IntArray, w: Int, h: Int, x: Int, y: Int, out: IntArray) {
        fun ch(sx: Int, sy: Int, c: Int) = src[sy.coerceIn(0, h - 1) * w + sx.coerceIn(0, w - 1)] shr (16 - 8 * c) and 255
        fun put(f: (Int) -> Double) { for (c in 0..2) out[c] = f(c).coerceIn(0.0, 255.0).toInt() }
        fun take(sx: Int, sy: Int) = put { ch(sx, sy, it).toDouble() }
        fun frame(rate: Double) = floor((l.time + 1) * rate + .001)
        val short = minOf(w, h)
        when (id) {
            "flicker" -> { val k = 1 - l["power"] * .6 * rnd(frame(l["rate"])); put { ch(x, y, it) * k } }
            "shake" -> { val f = frame(l["rate"]); val a = l["power"] * .08 * short
                take(x + floor((rnd(f + 1) - .5) * a + .5).toInt(), y + floor((rnd(f + 57) - .5) * a + .5).toInt()) }
            "blockglitch" -> { val f = frame(l["rate"]); val s = cell(l["size"], short); val row = floor(y / s)
                val hit = rnd(floor(x / s) * 7 + row * 131 + f * 17) < l["power"] * .5
                take(x + if (hit) floor((rnd(row + f) - .5) * 4 * s).toInt() else 0, y) }
            "scantear" -> { val f = frame(l["rate"]); val band = (y * l["bands"].toInt() / h).toDouble()
                val move = if (rnd(band + f * 13) < .4) floor((rnd(band * 3 + f) - .5) * l["power"] * .2 * w + .5).toInt() else 0
                take(x + move, y) }
            "signalloss" -> { val f = frame(l["rate"]); val s = cell(1.0 / 60, short); val row = floor(y / s)
                if (rnd(row + f * 29) < l["power"] * .5) { val g = 255 * rnd(floor(x / s) + row * 53 + f); put { g } } else take(x, y) }
            "vhs" -> { val f = frame(12.0); val s = cell(1.0 / 120, short); val row = floor(y / s)
                val jitter = floor((rnd(row + f * 5) - .5) * l["jitter"] * .02 * w + .5).toInt()
                val chroma = floor(l["shift"] * .03 * w + .5).toInt()
                val noise = (rnd(floor(x / s) + row * 311 + f * 7) - .5) * l["noise"] * 120
                put { ch(x + jitter + (it - 1) * chroma, y, it) + noise } }
            "dust" -> { val f = frame(12.0); val s = cell(1.0 / 80, short); val d = l["density"] * .02
                if (rnd(floor(x / s) + floor(y / s) * 211 + f * 97) < d) put { 255.0 }
                else if (rnd((x / 2) * 5 + f * 3) < d) put { (ch(x, y, it) + 255) / 2.0 } else take(x, y) }
            "filmburn" -> {
                val k = (1 - hypot(x - w * l["x"], y - h * l["y"]) / (l["size"] * max(w, h))).coerceIn(0.0, 1.0) * (.5 + .5 * rnd(frame(8.0)))
                put { ch(x, y, it) + (255 - ch(x, y, it)) * k * l.color("color")[it] / 255 }
            }
            "heathaze" -> take(floor(x + l["power"] * .02 * short * sin(y / (.04 * short) + (l.time + 1) * l["speed"]) + .5).toInt(), y)
            else -> { val a = l["power"] * .04 * short; val len = l["scale"] * short; val ph = (l.time + 1) * l["speed"]
                take(floor(x + a * sin(2 * PI * y / len + ph) * cos(2 * PI * x / (len * 1.7)) + .5).toInt(),
                    floor(y + a * sin(2 * PI * x / (len * 1.3) - ph) + .5).toInt()) }
        }
    }
}
