package com.vails.features.editor

import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Satu efek di stack. [amount] 0..1; [keys] (bila ada) menggantikannya sepanjang waktu. */
data class Fx(val type: String, val amount: Float = if (type in ProFx.TYPES) 1f else .5f, val on: Boolean = true, val keys: List<Keyframe> = emptyList(),
              val params: Map<String, ParamValue> = emptyMap()) {
    fun amountAt(t: Long) = EditState(exposure = amount, exposureKeys = keys).exposureAt(t).coerceIn(0f, 1f)
    val label get() = FxStack.TYPES[type] ?: type

    fun paramAt(p: FxParam, t: Long): Float {
        val v = params[p.id] ?: return p.default
        return p.clean(EditState(exposure = v.value, exposureKeys = v.keys).exposureAt(t))
    }
    fun blendAt(t: Long) = if (FxParams.BLEND in FxParams.extras(type)) paramAt(FxParams.BLEND, t) else 1f
    fun radiusAt(t: Long) = FxParams.extras(type).firstOrNull { it.id == "radius" }?.let { paramAt(it, t) } ?: .5f
    val flareX get() = paramAt(FxParams.FLARE_X, 0)
    val flareY get() = paramAt(FxParams.FLARE_Y, 0)
    fun valuesAt(t: Long) = FxParams.extras(type).associate { it.id to paramAt(it, t) }
    val animated get() = allKeys.isNotEmpty()
    /** Keyframe yang benar-benar dirender: parameter tak dikenal tidak ikut. */
    val allKeys get() = keys + FxParams.extras(type).flatMap { params[it.id]?.keys.orEmpty() }
    fun keysOf(p: FxParam) = if (p.id == FxParams.primary(type).id) keys else params[p.id]?.keys.orEmpty()

    /** Ubah parameter tambahan; bila sudah ber-keyframe, nilai ditulis sebagai key di [t]. */
    fun with(p: FxParam, v: Float, t: Long): Fx {
        val old = params[p.id] ?: ParamValue(p.default)
        val next = if (old.keys.isEmpty()) old.copy(value = p.clean(v))
            else old.copy(keys = (old.keys.filter { it.timeMs != t } + Keyframe(t, p.clean(v))).sortedBy { it.timeMs })
        return copy(params = params + (p.id to next))
    }
    /** Tambah atau ganti keyframe satu parameter di [t] dengan nilainya saat itu. */
    fun key(p: FxParam, t: Long): Fx {
        if (!p.keyframable) return this
        fun add(v: Float) = (keysOf(p).filter { it.timeMs != t } + Keyframe(t, v)).sortedBy { it.timeMs }
        if (p.id == FxParams.primary(type).id) return copy(keys = add(amountAt(t)))
        val old = params[p.id] ?: ParamValue(p.default)
        return copy(params = params + (p.id to old.copy(keys = add(paramAt(p, t)))))
    }
    /** Hapus keyframe satu parameter; nilainya dibekukan pada posisi [t]. */
    fun unkey(p: FxParam, t: Long) =
        if (p.id == FxParams.primary(type).id) copy(amount = amountAt(t), keys = emptyList())
        else copy(params = params + (p.id to ParamValue(paramAt(p, t))))
}

/** Operasi stack; urutan daftar = urutan render di preview dan ekspor. */
object FxStack {
    const val BLUR = "blur"
    const val SHARPEN = "sharpen"
    const val MAX = 8
    val TYPES = linkedMapOf(
        BLUR to "Gaussian Blur", SHARPEN to "Sharpen", "motion" to "Motion Blur", "glow" to "Glow", "flare" to "Lens Flare",
        "pixel" to "Pixelate", "lens" to "Distorsi Lensa", "grain" to "Film Grain", "hue" to "Hue",
    ).apply { putAll(ExtraFx.TYPES); putAll(ProFx.TYPES) }

    /** Sigma relatif terhadap sisi pendek agar preview kecil dan ekspor besar tampak sama. */
    fun sigma(amount: Float, shortSide: Int) = amount * .02f * shortSide
    fun unsharp(amount: Float) = amount * 2f
    fun motionRadius(amount: Float, shortSide: Int) = (amount * .04f * shortSide).roundToInt()
    fun block(amount: Float, shortSide: Int) = (amount * .06f * shortSide).roundToInt().coerceIn(1, 1024)
    fun glowSigma(shortSide: Int, radius: Float = .5f) = .03f * radius * shortSide
    fun lensK(amount: Float) = amount * .3f
    fun grain(amount: Float) = (amount * 40).roundToInt()
    fun degrees(amount: Float) = amount * 360f - 180f

    /** Arti satu-satunya parameter tiap efek; nilai tampil diturunkan dari rumus engine di atas. */
    class Param(val label: String, val format: (Float) -> String)

    private fun decimal(pattern: String, v: Float) = String.format(java.util.Locale.US, pattern, v)

    fun param(type: String) = when (type) {
        BLUR -> Param("Radius") { decimal("%.1f%% sisi", sigma(it, 100)) }
        SHARPEN -> Param("Ketajaman") { decimal("%.2f×", unsharp(it)) }
        "motion" -> Param("Panjang gerak") { decimal("%.1f%% sisi", it * 4f) }
        "glow" -> Param("Intensitas") { "${(it * 100).roundToInt()}%" }
        "flare" -> Param("Cahaya") { "${(it * 100).roundToInt()}%" }
        "pixel" -> Param("Ukuran blok") { decimal("%.1f%% sisi", it * 6f) }
        "lens" -> Param("Distorsi") { decimal("k1 %.2f", lensK(it)) }
        "grain" -> Param("Noise") { "${grain(it)}" }
        "hue" -> Param("Sudut") { "${degrees(it).toInt()}°" }
        in ExtraFx.TYPES, in ProFx.TYPES -> Param("Campuran") { "${(it * 100).roundToInt()}%" }
        else -> Param("Kekuatan") { "${(it * 100).roundToInt()}%" }
    }

    /** Filter FFmpeg untuk satu efek; null = tanpa perubahan. [tag] membuat label graph unik. */
    fun ffmpeg(type: String, amount: Float, shortSide: Int, tag: String, blend: Float = 1f, radius: Float = .5f,
               flareX: Float = .3f, flareY: Float = .3f, values: Map<String, Float> = emptyMap()): String? {
        fun n(v: Float) = String.format(java.util.Locale.US, "%.3f", v)
        if (type != "hue" && amount <= .001f) return null
        val core = when (type) {
            // RGB seperti preview: pada yuv420p, warna akan lebih buram daripada terang.
            BLUR -> "gblur=sigma=" + n(sigma(amount, shortSide))
            SHARPEN -> "unsharp=5:5:" + n(unsharp(amount))
            "motion" -> motionRadius(amount, shortSide).takeIf { it >= 1 }?.let { "avgblur=sizeX=$it:sizeY=1" }
            "glow" -> "format=gbrp,split[${tag}a][${tag}b];[${tag}b]gblur=sigma=${n(glowSigma(shortSide, radius))}[${tag}c];" +
                "[${tag}a][${tag}c]blend=all_mode=screen:all_opacity=${n(amount)}"
            "flare" -> {
                val light = "${n(amount * 255)}*exp(-(pow(X-W*${n(flareX)},2)+pow(Y-H*${n(flareY)},2))/(2*pow(${n(.3f * radius)}*min(W,H),2)))"
                "format=gbrp,geq=r='min(r(X,Y)+$light,255)':g='min(g(X,Y)+0.85*$light,255)':b='min(b(X,Y)+0.6*$light,255)'"
            }
            "pixel" -> block(amount, shortSide).takeIf { it >= 2 }?.let { "pixelize=w=$it:h=$it" }
            "lens" -> "lenscorrection=k1=" + n(lensK(amount))
            "grain" -> grain(amount).takeIf { it >= 1 }?.let { "noise=alls=$it:allf=t+u" }
            "hue" -> "hue=h=" + n(degrees(amount))
            else -> ExtraFx.ffmpeg(type, shortSide) ?: ProFx.ffmpeg(type, shortSide, values)
        } ?: return null
        val rgbCore = if (type == BLUR) "format=gbrp,$core" else core
        // Glow sudah mencampur sendiri lewat intensitasnya.
        val mix = if (type in ExtraFx.TYPES || type in ProFx.TYPES) amount else blend
        if (type == "glow" || mix >= .999f) return rgbCore
        if (mix <= .001f) return null
        // Asli jadi input pertama: saat enable=false, blend meloloskan gambar asli.
        return "format=gbrp,split[${tag}a][${tag}b];[${tag}b]$core,format=gbrp[${tag}c];" +
            "[${tag}a][${tag}c]blend=all_mode=normal:all_opacity=${n(1f - mix)}"
    }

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
    fun apply(type: String, px: IntArray, w: Int, h: Int, amount: Float, blend: Float = 1f, radius: Float = .5f,
              flareX: Float = .3f, flareY: Float = .3f, values: Map<String, Float> = emptyMap()) {
        if (type in ProFx.TYPES) return ProFx.apply(type, px, w, h, amount, values)
        if (type in ExtraFx.TYPES) return ExtraFx.apply(type, px, w, h, amount)
        if (type != "hue" && amount <= .001f || blend <= .001f) return
        val original = if (blend < .999f) px.copyOf() else null
        val side = minOf(w, h)
        when (type) {
            FxStack.BLUR -> blur(px, w, h, FxStack.sigma(amount, side))
            FxStack.SHARPEN -> sharpen(px, w, h, FxStack.unsharp(amount))
            "motion" -> motion(px, w, h, FxStack.motionRadius(amount, side))
            "glow" -> glow(px, w, h, FxStack.glowSigma(side, radius), amount)
            "flare" -> flare(px, w, h, amount, flareX, flareY, radius)
            "pixel" -> pixelate(px, w, h, FxStack.block(amount, side))
            "lens" -> lens(px, w, h, FxStack.lensK(amount))
            "grain" -> grain(px, FxStack.grain(amount))
            "hue" -> hue(px, FxStack.degrees(amount))
        }
        if (original != null) for (i in px.indices) {
            val a = original[i]; val b = px[i]
            fun mix(shift: Int): Int {
                val from = a ushr shift and 255
                return Math.round(from + ((b ushr shift and 255) - from) * blend) shl shift
            }
            px[i] = mix(24) or mix(16) or mix(8) or mix(0)
        }
    }

    private fun rgb(p: Int, r: Int, g: Int, b: Int) =
        (p and 0xFF000000.toInt()) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)

    fun motion(px: IntArray, w: Int, h: Int, r: Int) {
        if (r < 1) return
        val tmp = IntArray(px.size)
        box(px, tmp, h, w, w, 1, r)
        box(tmp, px, w, h, 1, w, 1)
    }

    fun glow(px: IntArray, w: Int, h: Int, sigma: Float, opacity: Float) {
        val soft = px.copyOf().also { blur(it, w, h, sigma) }
        for (i in px.indices) {
            val a = px[i]; val b = soft[i]
            fun c(shift: Int): Int {
                val x = a shr shift and 255
                val screen = 255 - (255 - x) * (255 - (b shr shift and 255)) / 255
                return x + ((screen - x) * opacity).roundToInt()
            }
            px[i] = rgb(a, c(16), c(8), c(0))
        }
    }

    fun flare(px: IntArray, w: Int, h: Int, amount: Float, fx: Float = .3f, fy: Float = .3f, size: Float = .5f) {
        val cx = w * fx; val cy = h * fy
        val reach = .3f * size * minOf(w, h)
        val spread = 2f * reach * reach
        for (y in 0 until h) for (x in 0 until w) {
            val light = amount * 255f * kotlin.math.exp(-((x - cx) * (x - cx) + (y - cy) * (y - cy)) / spread)
            val i = y * w + x; val p = px[i]
            px[i] = rgb(p, (p shr 16 and 255) + light.toInt(), (p shr 8 and 255) + (light * .85f).toInt(), (p and 255) + (light * .6f).toInt())
        }
    }

    fun pixelate(px: IntArray, w: Int, h: Int, size: Int) {
        if (size < 2) return
        for (top in 0 until h step size) for (left in 0 until w step size) {
            val bottom = minOf(top + size, h); val right = minOf(left + size, w)
            var r = 0; var g = 0; var b = 0
            for (y in top until bottom) for (x in left until right) {
                val p = px[y * w + x]
                r += p shr 16 and 255; g += p shr 8 and 255; b += p and 255
            }
            val count = (bottom - top) * (right - left)
            for (y in top until bottom) for (x in left until right) px[y * w + x] = rgb(px[y * w + x], r / count, g / count, b / count)
        }
    }

    /** Model radial yang sama dengan `lenscorrection` FFmpeg (k2 = 0). */
    fun lens(px: IntArray, w: Int, h: Int, k1: Float) {
        val src = px.copyOf()
        val cx = w / 2f; val cy = h / 2f
        val norm = 4f / (w.toFloat() * w + h.toFloat() * h)
        for (y in 0 until h) for (x in 0 until w) {
            val dx = x - cx; val dy = y - cy
            val m = 1f + k1 * (dx * dx + dy * dy) * norm
            val sx = (cx + dx * m).roundToInt(); val sy = (cy + dy * m).roundToInt()
            px[y * w + x] = if (sx in 0 until w && sy in 0 until h) src[sy * w + sx] else 0xFF000000.toInt()
        }
    }

    fun grain(px: IntArray, strength: Int) {
        if (strength < 1) return
        val random = java.util.Random(1)
        for (i in px.indices) {
            val d = random.nextInt(strength + 1) - strength / 2
            val p = px[i]
            px[i] = rgb(p, (p shr 16 and 255) + d, (p shr 8 and 255) + d, (p and 255) + d)
        }
    }

    fun hue(px: IntArray, degrees: Float) {
        val a = Math.toRadians(degrees.toDouble())
        val cos = kotlin.math.cos(a).toFloat(); val sin = kotlin.math.sin(a).toFloat()
        for (i in px.indices) {
            val p = px[i]
            val r = p shr 16 and 255; val g = p shr 8 and 255; val b = p and 255
            val y = .299f * r + .587f * g + .114f * b
            val u = .564f * (b - y); val v = .713f * (r - y)
            val nu = cos * u - sin * v; val nv = sin * u + cos * v
            val nr = y + 1.403f * nv; val nb = y + 1.773f * nu
            val ng = (y - .299f * nr - .114f * nb) / .587f
            px[i] = rgb(p, nr.roundToInt(), ng.roundToInt(), nb.roundToInt())
        }
    }

    /** Sama dengan filter gblur FFmpeg (steps=1, rekursif) agar preview dan ekspor cocok; biaya tidak naik dengan sigma. */
    fun blur(px: IntArray, w: Int, h: Int, sigma: Float) {
        if (sigma <= 0f) return
        val lambda = sigma.toDouble() * sigma / 2
        val nu = ((1 + 2 * lambda - sqrt(1 + 4 * lambda)) / (2 * lambda)).toFloat()
        val edge = 1f / (1f - nu)
        val scale = (nu / lambda).toFloat().let { it * it }
        val plane = FloatArray(px.size)
        fun pass(start: Int, length: Int, step: Int) {
            val last = start + (length - 1) * step
            plane[start] *= edge
            var i = start + step
            while (i <= last) { plane[i] += nu * plane[i - step]; i += step }
            plane[last] *= edge
            i = last
            while (i > start) { plane[i - step] += nu * plane[i]; i -= step }
        }
        for (shift in 0..24 step 8) {
            for (i in px.indices) plane[i] = (px[i] ushr shift and 255).toFloat()
            for (y in 0 until h) pass(y * w, w, 1)
            for (x in 0 until w) pass(x, h, w)
            val keep = (0xff shl shift).inv()
            for (i in px.indices) px[i] = (px[i] and keep) or ((plane[i] * scale).roundToInt().coerceIn(0, 255) shl shift)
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
