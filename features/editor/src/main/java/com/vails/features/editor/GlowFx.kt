package com.vails.features.editor

import java.util.Locale
import kotlin.math.*

/** Efek cahaya, detail, dan gambar tangan. Rumus FFmpeg dan preview harus setara. */
internal object GlowFx {
    val IDS = setOf("bloom", "neonglow", "halation", "streak", "dream", "clarity", "detail", "defocus", "bokeh", "halftone", "sketch", "paper")
    private fun n(v: Double) = String.format(Locale.US, "%.6f", v)
    private fun geq(c: (Int, String) -> String) =
        "geq=interpolation=nearest:" + "rgb".mapIndexed { i, p -> "$p='${c(i, p.toString())}'" }.joinToString(":")
    private const val LUMA = "(0.299*r(X,Y)+0.587*g(X,Y)+0.114*b(X,Y))"

    /** Titik sampel dalam satuan radius: kisi 5×5 atau cakram 13 titik. */
    private val GRID = List(25) { (it % 5 - 2) / 2.0 to (it / 5 - 2) / 2.0 }
    private val DISK = GRID.filter { (x, y) -> x * x + y * y <= 1.0 }

    fun ffmpeg(id: String, l: ProFx.Look): String {
        fun px(p: String, x: Double, y: Double) = "$p(clip(X+(${(x + .5).let { n(floor(it)) }}),0,W-1),clip(Y+(${n(floor(y + .5))}),0,H-1))"
        fun mean(points: List<Pair<Double, Double>>, r: Double, term: (Double, Double) -> String) =
            points.joinToString("+", "(", ")/${points.size}") { (i, j) -> term(i * r, j * r) }
        fun blur(p: String, r: Double, points: List<Pair<Double, Double>> = GRID) = mean(points, r) { x, y -> px(p, x, y) }
        fun screen(p: String, light: String) = "$p(X,Y)+(255-$p(X,Y))*clip($light,0,255)/255"
        return when (id) {
            "bloom", "halation" -> geq { c, p ->
                val bright = mean(GRID, l["radius"]) { x, y -> "max(0,${px(p, x, y)}-${l["threshold"].toInt()})" }
                val tint = if (id == "halation") "*${l.color("color")[c]}/255" else ""
                screen(p, "$bright*${n(l["power"] * 3)}$tint")
            }
            "neonglow" -> geq { c, p ->
                val light = mean(GRID, l["radius"]) { x, y -> "(${px("r", x, y)}+${px("g", x, y)}+${px("b", x, y)})/3" }
                screen(p, "$light*${n(l["power"] * 2)}*${l.color("color")[c]}/255")
            }
            "streak" -> {
                val a = l["angle"] * PI / 180
                val points = List(9) { (it - 4) / 4.0 * cos(a) to (it - 4) / 4.0 * sin(a) }
                geq { _, p -> screen(p, "${mean(points, l["length"]) { x, y -> "max(0,${px(p, x, y)}-${l["threshold"].toInt()})" }}*3") }
            }
            "dream" -> geq { _, p -> screen(p, "${blur(p, l["radius"])}*${n(l["power"])}") }
            "clarity" -> geq { _, p ->
                "clip($p(X,Y)+${n(l["power"])}*($p(X,Y)-${blur(p, l["radius"])})*(1-abs($p(X,Y)/127.5-1)),0,255)"
            }
            "detail" -> geq { _, p -> "clip($p(X,Y)+${n(l["power"])}*($p(X,Y)-${blur(p, l["radius"], DISK)}),0,255)" }
            "defocus" -> geq { _, p -> blur(p, l["radius"], DISK) }
            "bokeh" -> geq { _, p ->
                val top = DISK.drop(1).fold(DISK[0].let { (i, j) -> px(p, i * l["radius"], j * l["radius"]) }) { acc, (i, j) ->
                    "max($acc,${px(p, i * l["radius"], j * l["radius"])})"
                }
                "st(0,${blur(p, l["radius"], DISK)});ld(0)+${n(l["power"])}*($top-ld(0))"
            }
            "halftone" -> {
                val a = l["angle"] * PI / 180; val c = n(cos(a)); val s = n(sin(a))
                val size = "max(3,floor(${n(l["size"])}*min(W,H)+0.501))"
                geq { _, _ ->
                    "st(0,$size);st(1,X*$c+Y*$s);st(2,Y*$c-X*$s);" +
                        "st(3,hypot(ld(1)-(floor(ld(1)/ld(0))+0.5)*ld(0),ld(2)-(floor(ld(2)/ld(0))+0.5)*ld(0)));" +
                        "if(lt(ld(3),sqrt(max(0,1-$LUMA/255))*ld(0)*0.7),0,255)"
                }
            }
            "sketch" -> l["width"].toInt().let { t ->
                fun luma(x: String, y: String) = "(0.299*r($x,$y)+0.587*g($x,$y)+0.114*b($x,$y))"
                geq { _, _ ->
                    "clip(255-(abs(${luma("min(X+$t,W-1)", "Y")}-$LUMA)+abs(${luma("X", "min(Y+$t,H-1)")}-$LUMA))*${n(l["gain"])},0,255)"
                }
            }
            else -> geq { c, p ->
                "$p(X,Y)*(1-${n(l["power"])}+${n(l["power"])}*${l.color("color")[c]}/255)*" +
                    "(1-${n(l["grain"] * .4)}*mod(sin((floor(X/2)*7+floor(Y/2)*131)*12.9898)*43758.5453,1))"
            }
        }
    }

    fun pixel(id: String, l: ProFx.Look, src: IntArray, w: Int, h: Int, x: Int, y: Int, out: IntArray) {
        fun ch(sx: Int, sy: Int, c: Int) = src[sy.coerceIn(0, h - 1) * w + sx.coerceIn(0, w - 1)] shr (16 - 8 * c) and 255
        fun put(f: (Int) -> Double) { for (c in 0..2) out[c] = f(c).coerceIn(0.0, 255.0).toInt() }
        fun at(c: Int, dx: Double, dy: Double) = ch(x + floor(dx + .5).toInt(), y + floor(dy + .5).toInt(), c)
        fun mean(points: List<Pair<Double, Double>>, r: Double, term: (Double, Double) -> Double): Double {
            var sum = 0.0
            for ((i, j) in points) sum += term(i * r, j * r)
            return sum / points.size
        }
        fun blur(c: Int, r: Double, points: List<Pair<Double, Double>> = GRID) = mean(points, r) { dx, dy -> at(c, dx, dy).toDouble() }
        fun screen(c: Int, light: Double) = ch(x, y, c) + (255 - ch(x, y, c)) * light.coerceIn(0.0, 255.0) / 255
        fun luma(sx: Int, sy: Int) = .299 * ch(sx, sy, 0) + .587 * ch(sx, sy, 1) + .114 * ch(sx, sy, 2)
        fun over(c: Int, dx: Double, dy: Double) = max(0, at(c, dx, dy) - l["threshold"].toInt()).toDouble()
        when (id) {
            "bloom", "halation" -> put { c ->
                val light = mean(GRID, l["radius"]) { dx, dy -> over(c, dx, dy) } * (l["power"] * 3)
                screen(c, if (id == "halation") light * l.color("color")[c] / 255 else light)
            }
            "neonglow" -> {
                val light = mean(GRID, l["radius"]) { dx, dy -> (at(0, dx, dy) + at(1, dx, dy) + at(2, dx, dy)) / 3.0 }
                put { screen(it, light * (l["power"] * 2) * l.color("color")[it] / 255) }
            }
            "streak" -> {
                val a = l["angle"] * PI / 180
                val points = List(9) { (it - 4) / 4.0 * cos(a) to (it - 4) / 4.0 * sin(a) }
                put { c -> screen(c, mean(points, l["length"]) { dx, dy -> over(c, dx, dy) } * 3) }
            }
            "dream" -> put { screen(it, blur(it, l["radius"]) * l["power"]) }
            "clarity" -> put { ch(x, y, it) + l["power"] * (ch(x, y, it) - blur(it, l["radius"])) * (1 - abs(ch(x, y, it) / 127.5 - 1)) }
            "detail" -> put { ch(x, y, it) + l["power"] * (ch(x, y, it) - blur(it, l["radius"], DISK)) }
            "defocus" -> put { blur(it, l["radius"], DISK) }
            "bokeh" -> put { c ->
                val soft = blur(c, l["radius"], DISK)
                val top = DISK.maxOf { (i, j) -> at(c, i * l["radius"], j * l["radius"]) }
                soft + l["power"] * (top - soft)
            }
            "halftone" -> {
                val a = l["angle"] * PI / 180
                val s = max(3.0, floor(l["size"] * minOf(w, h) + .501))
                val u = x * cos(a) + y * sin(a); val v = y * cos(a) - x * sin(a)
                val d = hypot(u - (floor(u / s) + .5) * s, v - (floor(v / s) + .5) * s)
                val dot = if (d < sqrt(max(0.0, 1 - luma(x, y) / 255)) * s * .7) 0.0 else 255.0
                put { dot }
            }
            "sketch" -> {
                val t = l["width"].toInt(); val here = luma(x, y)
                val line = 255 - (abs(luma(x + t, y) - here) + abs(luma(x, y + t) - here)) * l["gain"]
                put { line }
            }
            else -> {
                val grain = (sin(((x / 2) * 7 + (y / 2) * 131) * 12.9898) * 43758.5453).mod(1.0)
                put { ch(x, y, it) * (1 - l["power"] + l["power"] * l.color("color")[it] / 255) * (1 - l["grain"] * .4 * grain) }
            }
        }
    }
}
