package com.vails.features.editor

import java.util.Locale
import kotlin.math.*

/** Efek berparameter. Setiap rumus ditulis dua kali (FFmpeg dan preview) dan harus setara. */
object ProFx {
    private fun f(id: String, label: String, d: Float, min: Float = 0f, max: Float = 1f, unit: String = "%", step: Float = .01f) =
        FxParam(id, label, label, ParamType.FLOAT, d, min, max, step, unit)
    private fun int(id: String, label: String, d: Int, min: Int, max: Int) =
        FxParam(id, label, label, ParamType.INT, d.toFloat(), min.toFloat(), max.toFloat(), 1f)
    private fun flag(id: String, label: String) = FxParam(id, label, label, ParamType.BOOL, 0f, 0f, 1f, 1f, keyframable = false)
    private fun pick(id: String, label: String, vararg o: String) =
        FxParam(id, label, label, ParamType.ENUM, 0f, 0f, o.size - 1f, 1f, keyframable = false, options = o.toList())
    /** RGB 24-bit muat tepat dalam Float; tidak diinterpolasi keyframe. */
    private fun color(id: String, label: String, d: Int) =
        FxParam(id, label, label, ParamType.COLOR, d.toFloat(), 0f, 0xFFFFFF.toFloat(), 1f, keyframable = false)

    class Def(val label: String, val category: EffectCategory, val params: List<FxParam>, val gpu: String = "")
    /** Satu konfigurasi per efek: id, nama, kategori, parameter, dan shader GPU (opsional). */
    private fun def(id: String, label: String, c: EffectCategory, vararg p: FxParam, gpu: String = "") =
        id to Def(label, c, p.toList(), gpu)

    val DEFS = linkedMapOf(
        def("temperature", "Temperature", EffectCategory.COLOR, f("temp", "Suhu", .3f, -1f), f("tint", "Tint", 0f, -1f)),
        def("levels", "Levels", EffectCategory.COLOR, int("black", "Hitam", 16, 0, 100), int("white", "Putih", 235, 150, 255), f("gamma", "Gamma", 1f, .2f, 3f, "")),
        def("splittone", "Split Toning", EffectCategory.COLOR, color("shadow", "Warna bayangan", 0x204080), color("light", "Warna terang", 0xFFB060)),
        def("tealorange", "Teal and Orange", EffectCategory.FILM, f("push", "Dorongan", .5f)),
        def("daynight", "Day for Night", EffectCategory.FILM, f("dark", "Gelap", .5f)),
        def("bitcrush", "Bit Crush", EffectCategory.STYLIZE, int("bits", "Bit", 3, 1, 7)),
        def("rgbsplit", "RGB Split", EffectCategory.STYLIZE, f("distance", "Jarak", .3f), flag("vertical", "Vertikal")),
        def("letterbox", "Letterbox", EffectCategory.FILM, pick("ratio", "Rasio", "2.39:1", "1.85:1", "4:3", "1:1"), color("color", "Warna", 0)),
        def("grid", "Grid", EffectCategory.TEXTURE, int("cells", "Kotak", 8, 2, 20), color("color", "Warna", 0xFFFFFF)),
        def("spotlight", "Spotlight", EffectCategory.LIGHT, f("x", "Posisi X", .5f), f("y", "Posisi Y", .5f), f("size", "Ukuran", .4f, .1f)),
        def("tile", "Tile", EffectCategory.DISTORTION, int("count", "Jumlah", 3, 2, 8)),
        def("wave", "Wave", EffectCategory.DISTORTION, f("amp", "Amplitudo", .3f), f("length", "Panjang gelombang", .25f, .05f), flag("vertical", "Tegak")),
    )
    private fun cx() = f("x", "Posisi X", .5f)
    private fun cy() = f("y", "Posisi Y", .5f)
    private fun rad() = f("radius", "Radius", .5f, .1f)
    private fun power() = f("power", "Kekuatan", .5f)
    private fun angle(d: Float, max: Float) = f("angle", "Sudut", d, 0f, max, "°", 1f)
    private fun edge() = int("width", "Tebal", 1, 1, 6)
    private fun limit() = int("threshold", "Ambang", 40, 5, 200)

    init {
        DEFS += listOf(
            def("twirl", "Twirl", EffectCategory.DISTORTION, angle(180f, 720f), rad(), cx(), cy()),
            def("bulge", "Bulge", EffectCategory.DISTORTION, power(), rad(), cx(), cy()),
            def("pinch", "Pinch", EffectCategory.DISTORTION, power(), rad(), cx(), cy()),
            def("ripple", "Ripple", EffectCategory.DISTORTION, f("amp", "Amplitudo", .4f), f("length", "Panjang gelombang", .15f, .05f, .5f), cx(), cy()),
            def("kaleido", "Kaleidoscope", EffectCategory.DISTORTION, int("segments", "Segmen", 6, 2, 12), angle(0f, 45f), cx(), cy()),
            def("emboss", "Emboss", EffectCategory.STYLIZE, angle(135f, 360f), int("depth", "Tinggi", 2, 1, 8)),
            def("highpass", "High Pass", EffectCategory.SHARPEN, int("radius", "Radius", 2, 1, 12)),
            def("edges", "Edge Detect", EffectCategory.STYLIZE, limit(), edge()),
            def("neonedge", "Neon Edges", EffectCategory.STYLIZE, color("color", "Warna", 0x00FFD0), f("gain", "Terang", 3f, 1f, 8f, ""), edge()),
            def("outline", "Outline", EffectCategory.STYLIZE, color("color", "Warna", 0), limit(), edge()),
            def("bleach", "Bleach Bypass", EffectCategory.FILM, f("push", "Kuat", .7f)),
            def("lightleak", "Light Leak", EffectCategory.LIGHT, color("color", "Warna", 0xFF7A30), f("x", "Posisi X", 0f), f("y", "Posisi Y", .3f), f("size", "Ukuran", .7f, .2f)),
            def("boxblur", "Box Blur", EffectCategory.BLUR, int("radius", "Radius", 4, 1, 20)),
            def("zoomblur", "Zoom Blur", EffectCategory.BLUR, power(), cx(), cy()),
            def("radialblur", "Radial Blur", EffectCategory.BLUR, angle(10f, 45f), cx(), cy()),
            def("dirblur", "Directional Blur", EffectCategory.BLUR, angle(0f, 90f), f("distance", "Jarak", .4f)),
            def("tiltshift", "Tilt Shift", EffectCategory.BLUR, f("position", "Posisi", .5f), f("band", "Lebar", .2f, 0f, .8f)),
            def("unsharp", "Unsharp Mask", EffectCategory.SHARPEN, int("radius", "Radius", 3, 1, 12), f("power", "Jumlah", 1f, 0f, 3f)),
            def("balance", "Color Balance", EffectCategory.COLOR, color("shadow", "Bayangan", 0x607890), color("mid", "Tengah", 0x808080), color("light", "Terang", 0x988878)),
            def("hexmosaic", "Hex Mosaic", EffectCategory.STYLIZE, f("size", "Ukuran", .05f, .02f, .2f)),
            def("polar", "Polar", EffectCategory.DISTORTION, pick("mode", "Mode", "Ke polar", "Dari polar")),
            def("crt", "CRT", EffectCategory.TEXTURE, f("bend", "Lengkung", .5f), f("lines", "Garis", .35f), int("gap", "Jarak garis", 2, 1, 8)),
            def("hologram", "Hologram", EffectCategory.STYLIZE, color("color", "Warna", 0x40E0FF), int("gap", "Jarak garis", 4, 2, 12)),
            def("noise", "Digital Noise", EffectCategory.TEXTURE, power(), int("size", "Ukuran", 1, 1, 8)),
            def("flicker", "Flicker", EffectCategory.MOTION, power(), int("rate", "Laju", 12, 2, 30)),
            def("shake", "Camera Shake", EffectCategory.MOTION, power(), int("rate", "Laju", 12, 2, 30)),
            def("blockglitch", "Block Glitch", EffectCategory.MOTION, power(), f("size", "Ukuran", .08f, .02f, .25f), int("rate", "Laju", 8, 1, 30)),
            def("scantear", "Scan Tear", EffectCategory.MOTION, int("bands", "Jumlah", 12, 3, 40), power(), int("rate", "Laju", 8, 1, 30)),
            def("signalloss", "Signal Loss", EffectCategory.MOTION, power(), int("rate", "Laju", 8, 1, 30)),
            def("vhs", "VHS", EffectCategory.FILM, f("noise", "Noise", .3f), f("shift", "Geser warna", .3f), f("jitter", "Getar", .4f)),
            def("dust", "Dust and Scratches", EffectCategory.TEXTURE, f("density", "Kepadatan", .4f)),
            def("filmburn", "Film Burn", EffectCategory.FILM, color("color", "Warna", 0xFF5A1E), f("x", "Posisi X", 1f), f("y", "Posisi Y", .5f), f("size", "Ukuran", .6f, .2f)),
            def("heathaze", "Heat Haze", EffectCategory.MOTION, power(), f("speed", "Laju", 6f, 1f, 15f, "")),
            def("turbulence", "Turbulent Displace", EffectCategory.DISTORTION, power(), f("scale", "Skala", .25f, .05f, .6f), f("speed", "Laju", 2f, 0f, 10f, "")),
            def("bloom", "Bloom", EffectCategory.LIGHT, limit(), int("radius", "Radius", 6, 1, 20), power(), gpu = FxShaders.bloom),
            def("neonglow", "Neon Glow", EffectCategory.LIGHT, color("color", "Warna", 0x30C0FF), int("radius", "Radius", 6, 1, 20), power(), gpu = FxShaders.neonglow),
            def("halation", "Halation", EffectCategory.LIGHT, limit(), color("color", "Warna", 0xFF4020), int("radius", "Radius", 8, 1, 20), power(), gpu = FxShaders.halation),
            def("streak", "Streak", EffectCategory.LIGHT, angle(0f, 90f), int("length", "Panjang", 12, 2, 40), limit(), gpu = FxShaders.streak),
            def("dream", "Dream", EffectCategory.LIGHT, int("radius", "Radius", 6, 1, 20), power(), gpu = FxShaders.dream),
            def("clarity", "Clarity", EffectCategory.SHARPEN, int("radius", "Radius", 10, 2, 24), f("power", "Jumlah", .8f, 0f, 2f), gpu = FxShaders.clarity),
            def("detail", "Detail Enhance", EffectCategory.SHARPEN, int("radius", "Radius", 2, 1, 8), f("power", "Jumlah", 1.5f, 0f, 3f), gpu = FxShaders.detail),
            def("defocus", "Defocus", EffectCategory.BLUR, int("radius", "Radius", 5, 1, 20), gpu = FxShaders.defocus),
            def("bokeh", "Bokeh", EffectCategory.BLUR, int("radius", "Radius", 6, 1, 20), f("power", "Highlight", .6f), gpu = FxShaders.bokeh),
            def("halftone", "Halftone", EffectCategory.STYLIZE, f("size", "Ukuran", .05f, .02f, .15f), angle(30f, 80f), gpu = FxShaders.halftone),
            def("sketch", "Sketch", EffectCategory.STYLIZE, edge(), f("gain", "Tebal garis", 3f, 1f, 8f, ""), gpu = FxShaders.sketch),
            def("paper", "Paper", EffectCategory.TEXTURE, color("color", "Warna kertas", 0xF2E8D0), f("grain", "Tekstur", .5f), f("power", "Opasitas", .7f), gpu = FxShaders.paper),
            def("surface", "Surface Blur", EffectCategory.BLUR, int("radius", "Radius", 6, 1, 20), int("threshold", "Ambang", 30, 5, 100)),
            def("godrays", "God Rays", EffectCategory.LIGHT, limit(), power(), cx(), f("y", "Posisi Y", .2f)),
            def("curves", "Curves", EffectCategory.COLOR, f("shadow", "Bayangan", -.4f, -1f, 1f), f("mid", "Tengah", 0f, -1f, 1f), f("light", "Terang", .4f, -1f, 1f)),
            def("cartoon", "Cartoon", EffectCategory.STYLIZE, int("levels", "Tingkat", 5, 3, 8), f("gain", "Garis", 4f, 0f, 10f, ""), edge()),
            def("oilpaint", "Oil Paint", EffectCategory.STYLIZE, int("radius", "Radius", 4, 1, 10)),
            def("watercolor", "Watercolor", EffectCategory.STYLIZE, int("radius", "Difusi", 5, 2, 12), power()),
            def("denoise", "Denoise", EffectCategory.SHARPEN, power()),
            def("median", "Median", EffectCategory.SHARPEN, int("radius", "Radius", 1, 1, 6)),
            def("crystallize", "Crystallize", EffectCategory.STYLIZE, f("size", "Ukuran", .05f, .02f, .2f)),
            def("triangulate", "Triangulate", EffectCategory.STYLIZE, f("size", "Ukuran", .08f, .02f, .25f)),
            def("datamosh", "Datamosh (tiruan)", EffectCategory.MOTION, power(), f("size", "Ukuran blok", .08f, .02f, .25f), int("rate", "Laju", 8, 1, 30)),
            def("pixelsort", "Pixel Sort (tiruan)", EffectCategory.STYLIZE, int("threshold", "Ambang", 100, 5, 220), int("length", "Panjang", 24, 4, 80)),
            def("echotrail", "Echo Trail (tiruan)", EffectCategory.MOTION, int("count", "Jumlah", 3, 1, 6), f("distance", "Jarak", .4f), angle(0f, 180f)),
            def("lightwrap", "Light Wrap", EffectCategory.LIGHT, int("radius", "Radius", 8, 1, 24), power()),
        )
    }

    val TYPES: Map<String, String> = DEFS.mapValues { it.value.label }

    private val RATIOS = floatArrayOf(2.39f, 1.85f, 4f / 3f, 1f)
    private fun n(v: Double) = String.format(Locale.US, "%.6f", v)
    private fun rgbOf(v: Float) = v.toInt().let { intArrayOf(it shr 16 and 255, it shr 8 and 255, it and 255) }

    internal class Look(val id: String, values: Map<String, Float>) {
        private val v = DEFS.getValue(id).params.associate { it.id to it.clean(values[it.id] ?: it.default) }
        operator fun get(key: String) = v.getValue(key).toDouble()
        /** Detik sejak awal keluaran (hanya preview; FFmpeg memakai T). */
        val time = (values["t"] ?: 0f).toDouble()
        fun color(key: String) = rgbOf(v.getValue(key))
    }

    /** Efek warna per kanal: ekspresi FFmpeg dan fungsinya. */
    private fun curve(l: Look, c: Int): Pair<String, (Int) -> Double>? {
        fun gain(k: Double) = "val*${n(k)}" to { x: Int -> x * n(k).toDouble() }
        return when (l.id) {
            "temperature" -> gain(1 + .2 * when (c) { 0 -> l["temp"]; 1 -> l["tint"]; else -> -l["temp"] })
            "daynight" -> gain(1 - l["dark"] * doubleArrayOf(1.0, .85, .35)[c])
            "levels" -> {
                val b = l["black"]; val span = l["white"] - b; val g = n(1 / l["gamma"])
                "255*pow(clip((val-${n(b)})/${n(span)},0,1),$g)" to { x: Int -> 255 * ((x - b) / span).coerceIn(0.0, 1.0).pow(g.toDouble()) }
            }
            "splittone" -> {
                val a = (l.color("shadow")[c] - 128) * .4; val z = (l.color("light")[c] - 128) * .4
                "val+${n(a)}*(1-val/255)+${n(z)}*val/255" to { x: Int -> x + a * (1 - x / 255.0) + z * x / 255.0 }
            }
            "tealorange" -> {
                val k = 80 * l["push"] * (1 - c)
                "val+${n(k)}*(val/255-0.5)" to { x: Int -> x + k * (x / 255.0 - .5) }
            }
            "bitcrush" -> {
                val bits = l["bits"].toInt(); val step = 256 / (1 shl bits); val top = (1 shl bits) - 1
                "floor(val/$step)*255/$top" to { x: Int -> (x / step) * 255.0 / top }
            }
            else -> null
        }
    }

    private fun shift(l: Look, shortSide: Int) = (l["distance"] * .05 * shortSide).roundToInt().coerceAtLeast(1)
    private fun geq(channel: (Int, String) -> String) = "geq=" + "rgb".mapIndexed { i, p -> "$p='${channel(i, p.toString())}'" }.joinToString(":")

    fun ffmpeg(id: String, shortSide: Int, values: Map<String, Float> = emptyMap()): String? {
        if (id !in DEFS) return null
        val l = Look(id, values)
        val filter = curve(l, 0)?.let { "lutrgb=r='${it.first}':g='${curve(l, 1)!!.first}':b='${curve(l, 2)!!.first}'" } ?: when (id) {
            "rgbsplit" -> shift(l, shortSide).let { if (l["vertical"] > 0) "rgbashift=rv=$it:bv=-$it" else "rgbashift=rh=$it:bh=-$it" }
            "letterbox" -> {
                val r = n(RATIOS[l["ratio"].toInt()].toDouble())
                val top = "floor((H-min(H,W/$r))/2)"; val side = "floor((W-min(W,H*$r))/2)"
                geq { c, p -> "if(lt(Y,$top)+gt(Y,H-1-$top)+lt(X,$side)+gt(X,W-1-$side),${l.color("color")[c]},$p(X,Y))" }
            }
            "grid" -> {
                val cell = "max(2,floor(min(W,H)/${l["cells"].toInt()}))"
                geq { c, p -> "if(eq(mod(X,$cell),0)+eq(mod(Y,$cell),0),${l.color("color")[c]},$p(X,Y))" }
            }
            "spotlight" -> geq { _, p -> "$p(X,Y)*clip(1.5-hypot(X-W*${n(l["x"])},Y-H*${n(l["y"])})/(${n(l["size"])}*min(W,H)),0.15,1)" }
            "tile" -> l["count"].toInt().let { k -> geq { _, p -> "$p(mod(X*$k,W),mod(Y*$k,H))" } }
            "wave" -> {
                val a = "${n(l["amp"] * .1)}*min(W,H)"; val len = "max(2,${n(l["length"])}*min(W,H))"
                if (l["vertical"] > 0) geq { _, p -> "$p(X,clip(floor(Y+$a*sin(2*PI*X/$len)+0.5),0,H-1))" }
                else geq { _, p -> "$p(clip(floor(X+$a*sin(2*PI*Y/$len)+0.5),0,W-1),Y)" }
            }
            in BatchFx.IDS -> BatchFx.ffmpeg(id, l)
            in TimeFx.IDS -> TimeFx.ffmpeg(id, l)
            in GlowFx.IDS -> GlowFx.ffmpeg(id, l)
            in FinalFx.IDS -> FinalFx.ffmpeg(id, l)
            else -> MoreFx.ffmpeg(id, l)
        }
        return "format=gbrp,$filter"
    }

    fun apply(id: String, px: IntArray, w: Int, h: Int, amount: Float, values: Map<String, Float> = emptyMap()) {
        if (id !in DEFS || amount <= .001f) return
        val l = Look(id, values)
        val src = px.copyOf()
        val luts = (0..2).map { c -> curve(l, c)?.second?.let { fn -> IntArray(256) { fn(it).coerceIn(0.0, 255.0).toInt() } } }
        val short = minOf(w, h)
        // Baris dibagi ke semua inti CPU; tiap piksel hanya membaca src.
        java.util.stream.IntStream.range(0, h).parallel().forEach { y -> for (x in 0 until w) {
            val i = y * w + x
            val p = src[i]
            fun at(sx: Int, sy: Int) = src[sy.coerceIn(0, h - 1) * w + sx.coerceIn(0, w - 1)]
            val out = IntArray(3) { c -> p shr (16 - 8 * c) and 255 }
            fun take(q: Int) { for (c in 0..2) out[c] = q shr (16 - 8 * c) and 255 }
            fun paint(rgb: IntArray) { rgb.copyInto(out) }
            if (luts[0] != null) for (c in 0..2) out[c] = luts[c]!![out[c]] else when (id) {
                "rgbsplit" -> {
                    val d = shift(l, short); val v = l["vertical"] > 0
                    out[0] = (if (v) at(x, y - d) else at(x - d, y)) shr 16 and 255
                    out[2] = (if (v) at(x, y + d) else at(x + d, y)) and 255
                }
                "letterbox" -> {
                    val r = RATIOS[l["ratio"].toInt()].toDouble()
                    val top = floor((h - min(h.toDouble(), w / r)) / 2); val side = floor((w - min(w.toDouble(), h * r)) / 2)
                    if (y < top || y > h - 1 - top || x < side || x > w - 1 - side) paint(l.color("color"))
                }
                "grid" -> {
                    val cell = max(2, short / l["cells"].toInt())
                    if (x % cell == 0 || y % cell == 0) paint(l.color("color"))
                }
                "spotlight" -> {
                    val k = (1.5 - hypot(x - w * l["x"], y - h * l["y"]) / (l["size"] * short)).coerceIn(.15, 1.0)
                    for (c in 0..2) out[c] = (out[c] * k).toInt()
                }
                "tile" -> l["count"].toInt().let { k -> take(at(x * k % w, y * k % h)) }
                "wave" -> {
                    val a = l["amp"] * .1 * short; val len = max(2.0, l["length"] * short)
                    if (l["vertical"] > 0) take(at(x, floor(y + a * sin(2 * PI * x / len) + .5).toInt()))
                    else take(at(floor(x + a * sin(2 * PI * y / len) + .5).toInt(), y))
                }
                in BatchFx.IDS -> BatchFx.pixel(id, l, src, w, h, x, y, out)
                in TimeFx.IDS -> TimeFx.pixel(id, l, src, w, h, x, y, out)
                in GlowFx.IDS -> GlowFx.pixel(id, l, src, w, h, x, y, out)
                in FinalFx.IDS -> FinalFx.pixel(id, l, src, w, h, x, y, out)
                else -> MoreFx.pixel(id, l, src, w, h, x, y, out)
            }
            var mixed = p and 0xff000000.toInt()
            for (c in 0..2) {
                val s = 16 - 8 * c; val from = p shr s and 255
                mixed = mixed or ((from + (out[c] - from) * amount).roundToInt() shl s)
            }
            px[i] = mixed
        } }
    }
}
