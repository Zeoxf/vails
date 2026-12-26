package com.vails.features.editor

import java.util.Locale
import kotlin.math.*

/** Efek tahap 2: warp, tepi, dan cahaya. Rumus FFmpeg dan preview harus setara. */
internal object MoreFx {
    private val WARPS = setOf("twirl", "bulge", "pinch", "ripple", "kaleido")
    private fun n(v: Double) = String.format(Locale.US, "%.6f", v)
    private fun geq(c: (Int, String) -> String) =
        "geq=interpolation=nearest:" + "rgb".mapIndexed { i, p -> "$p='${c(i, p.toString())}'" }.joinToString(":")
    private fun rad(deg: Double) = deg * PI / 180

    fun ffmpeg(id: String, l: ProFx.Look): String = when (id) {
        in WARPS -> {
            val cx = "W*${n(l["x"])}"; val cy = "H*${n(l["y"])}"
            // ld(0),ld(1) = jarak dari pusat; ld(2) = radius; ld(3) = sudut; ld(4) = radius sumber
            val head = "st(0,X-$cx);st(1,Y-$cy);st(2,hypot(ld(0),ld(1)));st(3,atan2(ld(1),ld(0)));st(4,ld(2));"
            val body = if (id == "kaleido") {
                val seg = n(2 * PI / l["segments"]); val rot = n(rad(l["angle"]))
                "st(5,mod(ld(3)-$rot,$seg));st(3,if(gt(ld(5),$seg/2),$seg-ld(5),ld(5))+$rot);"
            } else {
                val rr = if (id == "ripple") "1" else "(${n(l["radius"])}*min(W,H))"; val k = "max(ld(2)/$rr,0.001)"
                when (id) {
                    "twirl" -> "st(3,ld(3)+if(lt(ld(2),$rr),${n(rad(l["angle"]))}*pow(1-ld(2)/$rr,2),0));"
                    "bulge" -> "st(4,if(lt(ld(2),$rr),ld(2)*pow($k,${n(l["power"])}),ld(2)));"
                    "pinch" -> "st(4,if(lt(ld(2),$rr),ld(2)*pow($k,${n(-l["power"] / 2)}),ld(2)));"
                    else -> "st(4,ld(2)+${n(l["amp"] * .05)}*min(W,H)*sin(2*PI*ld(2)/max(2,${n(l["length"])}*min(W,H))));"
                }
            }
            geq { _, p -> "$head$body$p(clip(floor($cx+ld(4)*cos(ld(3))+0.5),0,W-1),clip(floor($cy+ld(4)*sin(ld(3))+0.5),0,H-1))" }
        }
        "emboss" -> {
            val dx = (cos(rad(l["angle"])) * l["depth"]).roundToInt(); val dy = (sin(rad(l["angle"])) * l["depth"]).roundToInt()
            geq { _, p -> "clip(128+$p(X,Y)-$p(clip(X-($dx),0,W-1),clip(Y-($dy),0,H-1)),0,255)" }
        }
        "highpass" -> l["radius"].toInt().let { d ->
            geq { _, p -> "clip(128+$p(X,Y)-($p(max(X-$d,0),Y)+$p(min(X+$d,W-1),Y)+$p(X,max(Y-$d,0))+$p(X,min(Y+$d,H-1)))/4,0,255)" }
        }
        "edges", "neonedge", "outline" -> {
            val t = l["width"].toInt()
            geq { c, p ->
                val g = "(abs($p(min(X+$t,W-1),Y)-$p(X,Y))+abs($p(X,min(Y+$t,H-1))-$p(X,Y)))"
                when (id) {
                    "edges" -> "if(gt($g,${l["threshold"].toInt()}),255,0)"
                    "neonedge" -> "min(255,$g*${n(l["gain"])})*${l.color("color")[c]}/255"
                    else -> "if(gt($g,${l["threshold"].toInt()}),${l.color("color")[c]},$p(X,Y))"
                }
            }
        }
        "bleach" -> geq { _, p ->
            "st(0,0.299*r(X,Y)+0.587*g(X,Y)+0.114*b(X,Y));clip($p(X,Y)+${n(l["push"])}*((ld(0)-128)*1.5+128-$p(X,Y))*0.6,0,255)"
        }
        else -> geq { c, p ->
            "st(0,clip(1-hypot(X-W*${n(l["x"])},Y-H*${n(l["y"])})/(${n(l["size"])}*max(W,H)),0,1));$p(X,Y)+(255-$p(X,Y))*ld(0)*${l.color("color")[c]}/255"
        }
    }

    /** Nilai RGB piksel (x, y) pada kekuatan penuh, ditulis ke [out]. */
    fun pixel(id: String, l: ProFx.Look, src: IntArray, w: Int, h: Int, x: Int, y: Int, out: IntArray) {
        fun ch(sx: Int, sy: Int, c: Int) = src[sy.coerceIn(0, h - 1) * w + sx.coerceIn(0, w - 1)] shr (16 - 8 * c) and 255
        fun put(f: (Int) -> Double) { for (c in 0..2) out[c] = f(c).coerceIn(0.0, 255.0).toInt() }
        val short = minOf(w, h)
        when (id) {
            in WARPS -> {
                val cx = w * l["x"]; val cy = h * l["y"]
                val d = hypot(x - cx, y - cy); var a = atan2(y - cy, x - cx); var r = d
                if (id == "kaleido") {
                    val seg = 2 * PI / l["segments"]; val rot = rad(l["angle"])
                    val m = (a - rot).mod(seg)
                    a = (if (m > seg / 2) seg - m else m) + rot
                } else if (id == "ripple") {
                    r = d + l["amp"] * .05 * short * sin(2 * PI * d / max(2.0, l["length"] * short))
                } else {
                    val rr = l["radius"] * short
                    if (d < rr) {
                        val k = max(d / rr, .001)
                        if (id == "twirl") a += rad(l["angle"]) * (1 - d / rr).pow(2)
                        else r = d * k.pow(if (id == "bulge") l["power"] else -l["power"] / 2)
                    }
                }
                val sx = floor(cx + r * cos(a) + .5).toInt(); val sy = floor(cy + r * sin(a) + .5).toInt()
                put { ch(sx, sy, it).toDouble() }
            }
            "emboss" -> {
                val dx = (cos(rad(l["angle"])) * l["depth"]).roundToInt(); val dy = (sin(rad(l["angle"])) * l["depth"]).roundToInt()
                put { 128.0 + ch(x, y, it) - ch(x - dx, y - dy, it) }
            }
            "highpass" -> l["radius"].toInt().let { d ->
                put { 128 + ch(x, y, it) - (ch(x - d, y, it) + ch(x + d, y, it) + ch(x, y - d, it) + ch(x, y + d, it)) / 4.0 }
            }
            "edges", "neonedge", "outline" -> {
                val t = l["width"].toInt()
                put { c ->
                    val g = abs(ch(x + t, y, c) - ch(x, y, c)) + abs(ch(x, y + t, c) - ch(x, y, c))
                    when (id) {
                        "edges" -> if (g > l["threshold"].toInt()) 255.0 else 0.0
                        "neonedge" -> min(255.0, g * l["gain"]) * l.color("color")[c] / 255
                        else -> (if (g > l["threshold"].toInt()) l.color("color")[c] else ch(x, y, c)).toDouble()
                    }
                }
            }
            "bleach" -> {
                val luma = .299 * ch(x, y, 0) + .587 * ch(x, y, 1) + .114 * ch(x, y, 2)
                put { ch(x, y, it) + l["push"] * ((luma - 128) * 1.5 + 128 - ch(x, y, it)) * .6 }
            }
            else -> {
                val k = (1 - hypot(x - w * l["x"], y - h * l["y"]) / (l["size"] * max(w, h))).coerceIn(0.0, 1.0)
                put { ch(x, y, it) + (255 - ch(x, y, it)) * k * l.color("color")[it] / 255 }
            }
        }
    }
}
