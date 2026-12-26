package com.vails.features.editor

import java.util.Locale
import kotlin.math.*

/**
 * Efek terakhir katalog. Datamosh, Echo Trail, Pixel Sort, dan Light Wrap adalah tiruan satu frame:
 * engine belum punya frame sebelumnya maupun layer latar per efek.
 */
internal object FinalFx {
    val IDS = setOf("surface", "godrays", "curves", "cartoon", "oilpaint", "watercolor", "denoise", "median",
        "crystallize", "triangulate", "datamosh", "pixelsort", "echotrail", "lightwrap")
    private fun n(v: Double) = String.format(Locale.US, "%.6f", v)
    private fun geq(c: (Int, String) -> String) =
        "geq=interpolation=nearest:" + "rgb".mapIndexed { i, p -> "$p='${c(i, p.toString())}'" }.joinToString(":")
    private fun at(p: String, x: String, y: String) = "$p(clip($x,0,W-1),clip($y,0,H-1))"
    private fun off(p: String, dx: Int, dy: Int) = at(p, "X+($dx)", "Y+($dy)")
    private fun rnd(e: String) = "mod(sin(($e)*12.9898)*43758.5453,1)"
    private fun rnd(v: Double) = (sin(v * 12.9898) * 43758.5453).mod(1.0)
    private fun cell(fraction: Double) = "max(4,floor(${n(fraction)}*min(W,H)+0.501))"
    private fun cell(fraction: Double, short: Int) = max(4.0, floor(fraction * short + .501))
    private fun px(v: Double) = floor(v + .5).toInt()

    /** Offset sampel bulat, sama persis untuk preview dan FFmpeg. */
    private val grids = java.util.concurrent.ConcurrentHashMap<Int, List<Pair<Int, Int>>>()
    private val quadrants = java.util.concurrent.ConcurrentHashMap<Int, List<Pair<Int, Int>>>()
    private fun grid(r: Int) = grids.getOrPut(r) { List(25) { px((it % 5 - 2) * r / 2.0) to px((it / 5 - 2) * r / 2.0) } }
    private fun quadrant(r: Int, sx: Int, sy: Int) = quadrants.getOrPut(r * 9 + (sx + 1) * 3 + (sy + 1)) {
        List(9) { sx * px((it % 3) * r / 2.0) to sy * px((it / 3) * r / 2.0) }
    }
    /** Pembulatan 6 desimal seperti [n], tanpa membuat string per piksel. */
    private fun round6(v: Double) = Math.round(v * 1e6) / 1e6
    private val QUADRANTS = listOf(-1 to -1, 1 to -1, -1 to 1, 1 to 1)
    private fun threshold(id: String, l: ProFx.Look) = if (id == "denoise") 4 + px(l["power"] * 56) else l["threshold"].toInt()
    private fun window(id: String, l: ProFx.Look) = if (id == "denoise") grid(2) else grid(l["radius"].toInt())
    private fun knots(l: ProFx.Look) =
        doubleArrayOf(0.0, 64 + l["shadow"] * 48, 128 + l["mid"] * 48, 192 + l["light"] * 48, 255.0)

    fun ffmpeg(id: String, l: ProFx.Look): String = when (id) {
        "surface", "denoise" -> threshold(id, l).let { th -> geq { _, p ->
            "st(1,0);st(2,0);" + window(id, l).joinToString("") { (dx, dy) ->
                "st(0,${off(p, dx, dy)});if(lte(abs(ld(0)-$p(X,Y)),$th),st(1,ld(1)+ld(0))+st(2,ld(2)+1),0);"
            } + "ld(1)/ld(2)"
        } }
        "median" -> l["radius"].toInt().let { r -> geq { _, p ->
            val v = listOf(off(p, -r, 0), off(p, r, 0), off(p, 0, -r), off(p, 0, r))
            "st(0,${v[0]});st(1,${v[1]});st(2,${v[2]});st(3,${v[3]});st(4,$p(X,Y));" +
                "st(5,max(min(ld(0),ld(1)),min(ld(2),ld(3))));st(6,min(max(ld(0),ld(1)),max(ld(2),ld(3))));" +
                "max(min(ld(4),ld(5)),min(max(ld(4),ld(5)),ld(6)))"
        } }
        "curves" -> knots(l).let { k ->
            val seg = (0..3).map { i -> "(${n(k[i])}+(val-${i * 64})*${n((k[i + 1] - k[i]) / if (i == 3) 63 else 64)})" }
            val e = "if(lt(val,64),${seg[0]},if(lt(val,128),${seg[1]},if(lt(val,192),${seg[2]},${seg[3]})))"
            "lutrgb=r='clip($e,0,255)':g='clip($e,0,255)':b='clip($e,0,255)'"
        }
        "godrays" -> geq { _, p ->
            val cx = "W*${n(l["x"])}"; val cy = "H*${n(l["y"])}"
            val sum = (0 until 12).joinToString("+") { i ->
                val k = n(1 - i / 12.0 * l["power"] * .6)
                "max(0,${at(p, "floor($cx+(X-$cx)*$k+0.5)", "floor($cy+(Y-$cy)*$k+0.5)")}-${l["threshold"].toInt()})"
            }
            "$p(X,Y)+(255-$p(X,Y))*clip(($sum)/4,0,255)/255"
        }
        "cartoon" -> l["levels"].toInt().let { levels -> geq { _, p ->
            val mean = grid(3).joinToString("+", "(", ")/25") { (dx, dy) -> off(p, dx, dy) }
            val t = l["width"].toInt()
            fun luma(dx: Int, dy: Int) = "(0.299*${off("r", dx, dy)}+0.587*${off("g", dx, dy)}+0.114*${off("b", dx, dy)})"
            "floor($mean*$levels/256)*255/${levels - 1}*" +
                "(1-clip((abs(${luma(t, 0)}-${luma(0, 0)})+abs(${luma(0, t)}-${luma(0, 0)}))*${n(l["gain"])}/255,0,1))"
        } }
        "oilpaint" -> l["radius"].toInt().let { r -> geq { _, p ->
            "st(2,1000000);" + QUADRANTS.joinToString("") { (sx, sy) ->
                "st(0,0);st(1,0);" + quadrant(r, sx, sy).joinToString("") { (dx, dy) ->
                    "st(4,${off(p, dx, dy)});st(0,ld(0)+ld(4));st(1,ld(1)+ld(4)*ld(4));"
                } + "st(5,ld(1)/9-(ld(0)/9)*(ld(0)/9));if(lt(ld(5),ld(2)),st(2,ld(5))+st(3,ld(0)/9),0);"
            } + "ld(3)"
        } }
        "watercolor" -> l["radius"].toInt().let { r -> geq { _, p ->
            val jx = "X+floor((${rnd("X*3+Y*157")}-0.5)*$r+0.5)"; val jy = "Y+floor((${rnd("X*113+Y*7")}-0.5)*$r+0.5)"
            val mean = grid(r).joinToString("+", "(", ")/25") { (dx, dy) -> at(p, "ld(0)+($dx)", "ld(1)+($dy)") }
            "st(0,$jx);st(1,$jy);$mean*(1-${n(l["power"])}*abs(${at(p, "ld(0)+$r", "ld(1)")}-${at(p, "ld(0)", "ld(1)")})/255)"
        } }
        "crystallize" -> geq { _, p ->
            val s = cell(l["size"])
            "st(6,$s);st(0,1000000000);" + (0..8).joinToString("") { i ->
                val gx = "(floor(X/ld(6))+${i % 3 - 1})"; val gy = "(floor(Y/ld(6))+${i / 3 - 1})"
                "st(3,($gx+${rnd("$gx*7+$gy*131")})*ld(6));st(4,($gy+${rnd("$gx*113+$gy*17")})*ld(6));" +
                    "st(5,(X-ld(3))*(X-ld(3))+(Y-ld(4))*(Y-ld(4)));if(lt(ld(5),ld(0)),st(0,ld(5))+st(1,ld(3))+st(2,ld(4)),0);"
            } + at(p, "floor(ld(1))", "floor(ld(2))")
        }
        "triangulate" -> geq { _, p ->
            "st(0,${cell(l["size"])});st(1,floor(X/ld(0)));st(2,floor(Y/ld(0)));st(3,mod(ld(1)+ld(2),2));" +
                "st(4,X/ld(0)-ld(1));st(5,Y/ld(0)-ld(2));st(6,lt(ld(5),if(ld(3),1-ld(4),ld(4))));" +
                "st(7,if(ld(6),2/3,1/3));st(8,if(ld(6),1/3,2/3));st(7,if(ld(3),1-ld(7),ld(7)));" +
                at(p, "floor((ld(1)+ld(7))*ld(0))", "floor((ld(2)+ld(8))*ld(0))")
        }
        "datamosh" -> geq { _, p ->
            "st(0,${cell(l["size"])});st(1,floor((T+1)*${l["rate"].toInt()}+0.001));st(2,floor(X/ld(0)));st(3,floor(Y/ld(0)));" +
                "st(4,ld(2)*7+ld(3)*131+floor(ld(1)/3)*17);st(5,lt(${rnd("ld(4)")},${n(l["power"] * .6)}));" +
                "st(6,floor((${rnd("ld(4)+5")}-0.5)*ld(0)*(1+mod(ld(1),3))+0.5));st(7,ld(3)*ld(0));" +
                at(p, "X+if(ld(5),ld(6),0)", "if(ld(5),ld(7)+mod(Y-ld(7),max(1,floor(ld(0)/4))),Y)")
        }
        "pixelsort" -> l["length"].toInt().let { len -> geq { _, p ->
            val top = (1..12).fold("$p(X,Y)") { acc, k -> "max($acc,${off(p, 0, px(k * len / 12.0))})" }
            "if(gt(0.299*r(X,Y)+0.587*g(X,Y)+0.114*b(X,Y),${l["threshold"].toInt()}),$top,$p(X,Y))"
        } }
        "echotrail" -> geq { _, p ->
            val a = l["angle"] * PI / 180
            (1..l["count"].toInt()).fold("$p(X,Y)") { acc, i ->
                val d = i * l["distance"] * .15
                "max($acc,${at(p, "X-floor(${n(d * cos(a))}*min(W,H)+0.5)", "Y-floor(${n(d * sin(a))}*min(W,H)+0.5)")}*${n(.75.pow(i))})"
            }
        }
        else -> geq { _, p ->
            val mean = grid(l["radius"].toInt()).joinToString("+", "(", ")/25") { (dx, dy) -> off(p, dx, dy) }
            "clip($p(X,Y)+max(0,$mean-$p(X,Y))*${n(l["power"] * 1.5)},0,255)"
        }
    }

    fun pixel(id: String, l: ProFx.Look, src: IntArray, w: Int, h: Int, x: Int, y: Int, out: IntArray) {
        fun ch(sx: Int, sy: Int, c: Int) = src[sy.coerceIn(0, h - 1) * w + sx.coerceIn(0, w - 1)] shr (16 - 8 * c) and 255
        fun put(f: (Int) -> Double) { for (c in 0..2) out[c] = f(c).coerceIn(0.0, 255.0).toInt() }
        fun take(sx: Int, sy: Int) = put { ch(sx, sy, it).toDouble() }
        fun mean(c: Int, points: List<Pair<Int, Int>>, cx: Int = x, cy: Int = y): Double {
            var sum = 0
            for ((dx, dy) in points) sum += ch(cx + dx, cy + dy, c)
            return sum.toDouble() / points.size
        }
        fun luma(sx: Int, sy: Int) = .299 * ch(sx, sy, 0) + .587 * ch(sx, sy, 1) + .114 * ch(sx, sy, 2)
        val short = minOf(w, h)
        when (id) {
            "surface", "denoise" -> { val th = threshold(id, l); val points = window(id, l)
                put { c -> val here = ch(x, y, c); var sum = 0; var count = 0
                    for ((dx, dy) in points) { val v = ch(x + dx, y + dy, c); if (abs(v - here) <= th) { sum += v; count++ } }
                    sum.toDouble() / count } }
            "median" -> { val r = l["radius"].toInt()
                put { c -> val v = intArrayOf(ch(x - r, y, c), ch(x + r, y, c), ch(x, y - r, c), ch(x, y + r, c), ch(x, y, c))
                    v.sort(); v[2].toDouble() } }
            "curves" -> { val k = knots(l)
                put { c -> val v = ch(x, y, c); val i = minOf(v / 64, 3)
                    k[i] + (v - i * 64) * (k[i + 1] - k[i]) / if (i == 3) 63 else 64 } }
            "godrays" -> { val cx = w * round6(l["x"]); val cy = h * round6(l["y"])
                put { c -> var sum = 0
                    for (i in 0 until 12) { val k = round6(1 - i / 12.0 * l["power"] * .6)
                        sum += max(0, ch(px(cx + (x - cx) * k), px(cy + (y - cy) * k), c) - l["threshold"].toInt()) }
                    ch(x, y, c) + (255 - ch(x, y, c)) * (sum / 4.0).coerceIn(0.0, 255.0) / 255 } }
            "cartoon" -> { val levels = l["levels"].toInt(); val t = l["width"].toInt(); val here = luma(x, y)
                val keep = 1 - ((abs(luma(x + t, y) - here) + abs(luma(x, y + t) - here)) * l["gain"] / 255).coerceIn(0.0, 1.0)
                val points = grid(3)
                put { c -> floor(mean(c, points) * levels / 256) * 255 / (levels - 1) * keep } }
            "oilpaint" -> { val r = l["radius"].toInt()
                put { c -> var best = 1000000.0; var value = 0.0
                    for ((sx, sy) in QUADRANTS) {
                        var sum = 0.0; var square = 0.0
                        for ((dx, dy) in quadrant(r, sx, sy)) { val v = ch(x + dx, y + dy, c).toDouble(); sum += v; square += v * v }
                        val spread = square / 9 - (sum / 9) * (sum / 9)
                        if (spread < best) { best = spread; value = sum / 9 }
                    }
                    value } }
            "watercolor" -> { val r = l["radius"].toInt()
                val jx = x + floor((rnd(x * 3.0 + y * 157) - .5) * r + .5).toInt()
                val jy = y + floor((rnd(x * 113.0 + y * 7) - .5) * r + .5).toInt()
                val points = grid(r)
                put { mean(it, points, jx, jy) * (1 - l["power"] * abs(ch(jx + r, jy, it) - ch(jx, jy, it)) / 255) } }
            "crystallize" -> { val s = cell(l["size"], short)
                var best = 1e9; var bx = 0.0; var by = 0.0
                for (i in 0..8) {
                    val gx = floor(x / s) + (i % 3 - 1); val gy = floor(y / s) + (i / 3 - 1)
                    val cx = (gx + rnd(gx * 7 + gy * 131)) * s; val cy = (gy + rnd(gx * 113 + gy * 17)) * s
                    val d = (x - cx) * (x - cx) + (y - cy) * (y - cy)
                    if (d < best) { best = d; bx = cx; by = cy }
                }
                take(floor(bx).toInt(), floor(by).toInt()) }
            "triangulate" -> { val s = cell(l["size"], short)
                val gx = floor(x / s); val gy = floor(y / s); val flip = (gx + gy).mod(2.0) != 0.0
                val fx = x / s - gx; val upper = y / s - gy < if (flip) 1 - fx else fx
                val u = if (upper) 2.0 / 3 else 1.0 / 3; val v = if (upper) 1.0 / 3 else 2.0 / 3
                take(floor((gx + if (flip) 1 - u else u) * s).toInt(), floor((gy + v) * s).toInt()) }
            "datamosh" -> { val s = cell(l["size"], short); val f = floor((l.time + 1) * l["rate"].toInt() + .001)
                val bx = floor(x / s); val by = floor(y / s); val seed = bx * 7 + by * 131 + floor(f / 3) * 17
                if (rnd(seed) < l["power"] * .6) {
                    val dx = floor((rnd(seed + 5) - .5) * s * (1 + f.mod(3.0)) + .5).toInt(); val top = by * s
                    take(x + dx, (top + (y - top).mod(max(1.0, floor(s / 4)))).toInt())
                } else take(x, y) }
            "pixelsort" -> { val len = l["length"].toInt()
                if (luma(x, y) > l["threshold"].toInt()) put { c -> var top = ch(x, y, c)
                    for (k in 1..12) top = max(top, ch(x, y + px(k * len / 12.0), c)); top.toDouble() }
                else take(x, y) }
            "echotrail" -> { val a = l["angle"] * PI / 180; val count = l["count"].toInt()
                put { c -> var top = ch(x, y, c).toDouble()
                    for (i in 1..count) { val d = i * l["distance"] * .15
                        val dx = floor(d * cos(a) * short + .5).toInt(); val dy = floor(d * sin(a) * short + .5).toInt()
                        top = max(top, ch(x - dx, y - dy, c) * .75.pow(i)) }
                    top } }
            else -> { val points = grid(l["radius"].toInt())
                put { ch(x, y, it) + max(0.0, mean(it, points) - ch(x, y, it)) * (l["power"] * 1.5) } }
        }
    }
}
