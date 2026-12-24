package com.vails.features.editor

import java.util.Locale
import kotlin.math.*

/** Efek tahap 3: blur arah, mosaik, warna, dan layar. Rumus FFmpeg dan preview harus setara. */
internal object BatchFx {
    val IDS = setOf("boxblur", "zoomblur", "radialblur", "dirblur", "tiltshift", "unsharp", "balance", "hexmosaic", "polar", "crt", "hologram", "noise")
    private fun n(v: Double) = String.format(Locale.US, "%.6f", v)
    private fun geq(c: (Int, String) -> String) =
        "geq=interpolation=nearest:" + "rgb".mapIndexed { i, p -> "$p='${c(i, p.toString())}'" }.joinToString(":")

    /** Rata-rata beberapa sampel; [at] memberi koordinat sampel ke-i untuk FFmpeg. */
    private fun average(p: String, count: Int, at: (Int) -> Pair<String, String>) = (0 until count).joinToString("+", "(", ")/$count") {
        val (x, y) = at(it); "$p(clip(floor($x+0.5),0,W-1),clip(floor($y+0.5),0,H-1))"
    }
    private fun step(i: Int) = i / 8.0 - .5
    private fun grid(i: Int) = Pair(i % 5 - 2, i / 5 - 2)
    private fun dir(l: ProFx.Look) = Pair(cos(l["angle"] * PI / 180), sin(l["angle"] * PI / 180))

    fun ffmpeg(id: String, l: ProFx.Look): String = when (id) {
        "boxblur" -> geq { _, p -> average(p, 25) { val (i, j) = grid(it); "X+${n(i * l["radius"] / 2)}" to "Y+${n(j * l["radius"] / 2)}" } }
        "zoomblur" -> geq { _, p -> average(p, 9) {
            val k = n(1 + step(it) * l["power"] * .3)
            "W*${n(l["x"])}+(X-W*${n(l["x"])})*$k" to "H*${n(l["y"])}+(Y-H*${n(l["y"])})*$k" } }
        "radialblur" -> geq { _, p -> average(p, 9) {
            val a = step(it) * l["angle"] * PI / 180; val c = n(cos(a)); val s = n(sin(a))
            val dx = "(X-W*${n(l["x"])})"; val dy = "(Y-H*${n(l["y"])})"
            "W*${n(l["x"])}+$dx*$c-$dy*$s" to "H*${n(l["y"])}+$dx*$s+$dy*$c" } }
        "dirblur" -> dir(l).let { (c, s) -> geq { _, p -> average(p, 9) {
            val d = n(step(it) * l["distance"] * .15); "X+$d*$c*min(W,H)" to "Y+$d*$s*min(W,H)" } } }
        "tiltshift" -> geq { _, p ->
            val r = "(floor(clip((abs(Y-H*${n(l["position"])})-H*${n(l["band"] / 2)})/(H*0.2),0,1)*min(W,H)*0.08+0.001)/4)"
            average(p, 25) { val (i, j) = grid(it); "X+$i*$r" to "Y+$j*$r" }
        }
        "unsharp" -> geq { _, p ->
            val blur = average(p, 25) { val (i, j) = grid(it); "X+${n(i * l["radius"] / 2)}" to "Y+${n(j * l["radius"] / 2)}" }
            "clip($p(X,Y)+${n(l["power"])}*($p(X,Y)-$blur),0,255)"
        }
        "balance" -> {
            val s = l.color("shadow"); val m = l.color("mid"); val h = l.color("light")
            "lutrgb=" + "rgb".mapIndexed { c, p ->
                "$p='clip(val+${n((s[c] - 128) * .4)}*pow(1-val/255,2)+${n((m[c] - 128) * .8)}*(val/255)*(1-val/255)+${n((h[c] - 128) * .4)}*pow(val/255,2),0,255)'"
            }.joinToString(":")
        }
        "hexmosaic" -> {
            val a = "max(3,floor(${n(l["size"])}*min(W,H)+0.501))"; val b = "floor($a*1.732+0.5)"
            val head = "st(0,(floor(X/$a)+0.5)*$a);st(1,(floor(Y/$b)+0.5)*$b);st(2,floor(X/$a+0.5)*$a);st(3,floor(Y/$b+0.5)*$b);" +
                "st(4,lt(hypot(X-ld(0),Y-ld(1)),hypot(X-ld(2),Y-ld(3))));"
            geq { _, p -> "$head$p(clip(floor(if(ld(4),ld(0),ld(2))),0,W-1),clip(floor(if(ld(4),ld(1),ld(3))),0,H-1))" }
        }
        "polar" -> geq { _, p ->
            val body = if (l["mode"] < 1) "st(0,(atan2(Y-H/2,X-W/2)/(2*PI)+0.5)*(W-1));st(1,hypot(X-W/2,Y-H/2)/(min(W,H)/2)*(H-1));"
            else "st(2,(X/W-0.5)*2*PI);st(3,Y/H*min(W,H)/2);st(0,W/2+ld(3)*cos(ld(2)));st(1,H/2+ld(3)*sin(ld(2)));"
            "$body$p(clip(floor(ld(0)+0.5),0,W-1),clip(floor(ld(1)+0.5),0,H-1))"
        }
        "crt" -> geq { _, p ->
            val head = "st(0,2*X/W-1);st(1,2*Y/H-1);st(2,1+${n(l["bend"] * .15)}*(ld(0)*ld(0)+ld(1)*ld(1)));" +
                "st(3,floor((ld(0)*ld(2)+1)*W/2+0.5));st(4,floor((ld(1)*ld(2)+1)*H/2+0.5));"
            "${head}if(lt(ld(3),0)+gt(ld(3),W-1)+lt(ld(4),0)+gt(ld(4),H-1),0,$p(ld(3),ld(4))*if(mod(floor(Y/${l["gap"].toInt()}),2),${n(1 - l["lines"])},1))"
        }
        "hologram" -> geq { c, _ ->
            "(0.299*r(X,Y)+0.587*g(X,Y)+0.114*b(X,Y))*${l.color("color")[c]}/255*if(lt(mod(Y,${l["gap"].toInt()}),1),0.3,1)"
        }
        else -> l["size"].toInt().let { s -> geq { _, p ->
            "clip($p(X,Y)+(mod(sin(floor(X/$s)*12.9898+floor(Y/$s)*78.233)*43758.5453,1)-0.5)*${n(l["power"] * 160)},0,255)"
        } }
    }

    fun pixel(id: String, l: ProFx.Look, src: IntArray, w: Int, h: Int, x: Int, y: Int, out: IntArray) {
        fun ch(sx: Int, sy: Int, c: Int) = src[sy.coerceIn(0, h - 1) * w + sx.coerceIn(0, w - 1)] shr (16 - 8 * c) and 255
        fun put(f: (Int) -> Double) { for (c in 0..2) out[c] = f(c).coerceIn(0.0, 255.0).toInt() }
        fun near(v: Double) = floor(v + .5).toInt()
        fun take(sx: Double, sy: Double) = put { ch(near(sx), near(sy), it).toDouble() }
        fun mean(count: Int, at: (Int) -> Pair<Double, Double>): IntArray {
            val sum = IntArray(3)
            for (i in 0 until count) { val (sx, sy) = at(i); for (c in 0..2) sum[c] += ch(near(sx), near(sy), c) }
            return IntArray(3) { sum[it] / count }
        }
        fun boxed(r: Double) = mean(25) { val (i, j) = grid(it); (x + i * r) to (y + j * r) }
        val short = minOf(w, h)
        when (id) {
            "boxblur" -> boxed(l["radius"] / 2).copyInto(out)
            "zoomblur" -> mean(9) { val k = 1 + step(it) * l["power"] * .3; val cx = w * l["x"]; val cy = h * l["y"]
                (cx + (x - cx) * k) to (cy + (y - cy) * k) }.copyInto(out)
            "radialblur" -> mean(9) { val a = step(it) * l["angle"] * PI / 180; val cx = w * l["x"]; val cy = h * l["y"]
                (cx + (x - cx) * cos(a) - (y - cy) * sin(a)) to (cy + (x - cx) * sin(a) + (y - cy) * cos(a)) }.copyInto(out)
            "dirblur" -> dir(l).let { (c, s) -> mean(9) { val d = step(it) * l["distance"] * .15
                (x + d * c * short) to (y + d * s * short) }.copyInto(out) }
            "tiltshift" -> boxed(floor(((abs(y - h * l["position"]) - h * l["band"] / 2) / (h * .2)).coerceIn(0.0, 1.0) * short * .08 + .001) / 4).copyInto(out)
            "unsharp" -> boxed(l["radius"] / 2).let { b -> put { ch(x, y, it) + l["power"] * (ch(x, y, it) - b[it]) } }
            "balance" -> {
                val s = l.color("shadow"); val m = l.color("mid"); val hi = l.color("light")
                put { c -> val v = ch(x, y, c); val t = v / 255.0
                    v + (s[c] - 128) * .4 * (1 - t).pow(2) + (m[c] - 128) * .8 * t * (1 - t) + (hi[c] - 128) * .4 * t * t }
            }
            "hexmosaic" -> {
                val a = max(3.0, floor(l["size"] * short + .501)); val b = floor(a * 1.732 + .5)
                val x1 = (floor(x / a) + .5) * a; val y1 = (floor(y / b) + .5) * b
                val x2 = floor(x / a + .5) * a; val y2 = floor(y / b + .5) * b
                val first = hypot(x - x1, y - y1) < hypot(x - x2, y - y2)
                put { ch(floor(if (first) x1 else x2).toInt(), floor(if (first) y1 else y2).toInt(), it).toDouble() }
            }
            "polar" -> if (l["mode"] < 1) take((atan2(y - h / 2.0, x - w / 2.0) / (2 * PI) + .5) * (w - 1), hypot(x - w / 2.0, y - h / 2.0) / (short / 2.0) * (h - 1))
                else { val a = (x.toDouble() / w - .5) * 2 * PI; val r = y.toDouble() / h * short / 2
                    take(w / 2.0 + r * cos(a), h / 2.0 + r * sin(a)) }
            "crt" -> {
                val u = 2.0 * x / w - 1; val v = 2.0 * y / h - 1; val k = 1 + l["bend"] * .15 * (u * u + v * v)
                val sx = floor((u * k + 1) * w / 2 + .5).toInt(); val sy = floor((v * k + 1) * h / 2 + .5).toInt()
                val dim = if (y / l["gap"].toInt() % 2 == 1) 1 - l["lines"] else 1.0
                put { if (sx < 0 || sx >= w || sy < 0 || sy >= h) 0.0 else ch(sx, sy, it) * dim }
            }
            "hologram" -> {
                val luma = .299 * ch(x, y, 0) + .587 * ch(x, y, 1) + .114 * ch(x, y, 2)
                val dim = if (y % l["gap"].toInt() == 0) .3 else 1.0
                put { luma * l.color("color")[it] / 255 * dim }
            }
            else -> {
                val s = l["size"].toInt()
                val k = (sin((x / s) * 12.9898 + (y / s) * 78.233) * 43758.5453).mod(1.0) - .5
                put { ch(x, y, it) + k * l["power"] * 160 }
            }
        }
    }
}
