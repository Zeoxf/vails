package com.vails.features.art

import kotlin.math.*

enum class Blend { NORMAL, MULTIPLY, SCREEN, OVERLAY }

/** [px] ARGB (alpha lurus) dipakai bersama oleh salinan meta, sehingga delta undo tetap berlaku. */
data class Layer(val name: String, val px: IntArray, val visible: Boolean = true, val opacity: Float = 1f, val blend: Blend = Blend.NORMAL)

class ArtEngine(val w: Int, val h: Int, start: List<Layer> = listOf(Layer("Latar", IntArray(w * h) { -1 }), Layer("Sketsa", IntArray(w * h)))) {
    var layers = start; private set
    var active = start.lastIndex
    var dirty = false
    private class Step(val undo: () -> Unit, val redo: () -> Unit)
    private val undos = ArrayDeque<Step>()
    private val redos = ArrayDeque<Step>()

    private fun push(s: Step) { undos.addLast(s); if (undos.size > 30) undos.removeFirst(); redos.clear(); dirty = true }
    fun undo() = undos.removeLastOrNull()?.let { it.undo(); redos.addLast(it); dirty = true; true } ?: false
    fun redo() = redos.removeLastOrNull()?.let { it.redo(); undos.addLast(it); dirty = true; true } ?: false

    private fun stack(next: List<Layer>, at: Int) {
        val old = layers; val oldAt = active
        val to = at.coerceIn(0, next.lastIndex)
        layers = next; active = to
        push(Step({ layers = old; active = oldAt }, { layers = next; active = to }))
    }
    fun add() { if (layers.size < MAX_LAYERS) stack(layers + Layer("Layer ${layers.size + 1}", IntArray(w * h)), layers.size) }
    fun remove() { if (layers.size > 1) stack(layers.filterIndexed { i, _ -> i != active }, active - 1) }
    fun move(by: Int) {
        val to = active + by
        if (to in layers.indices) stack(layers.toMutableList().also { it.add(to, it.removeAt(active)) }, to)
    }
    fun change(f: (Layer) -> Layer) = stack(layers.mapIndexed { i, l -> if (i == active) f(l) else l }, active)

    fun duplicate() {
        if (layers.size >= MAX_LAYERS) return
        val source = layers[active]
        val copy = source.copy(name = source.name + " salinan", px = source.px.copyOf())
        stack(layers.toMutableList().also { it.add(active + 1, copy) }, active + 1)
    }

    /** Satukan layer aktif ke layer di bawahnya. */
    fun mergeDown() {
        if (active == 0) return
        val top = layers[active]
        val low = layers[active - 1]
        val px = IntArray(w * h) {
            var out = if (low.visible) mix(0, low.px[it], low.opacity, Blend.NORMAL) else 0
            if (top.visible) out = mix(out, top.px[it], top.opacity, top.blend)
            out
        }
        val merged = low.copy(px = px, visible = true, opacity = 1f)
        stack(layers.toMutableList().also { it[active - 1] = merged; it.removeAt(active) }, active - 1)
    }

    fun addImage(px: IntArray) {
        if (layers.size < MAX_LAYERS && px.size == w * h) stack(layers + Layer("Gambar", px), layers.size)
    }

    fun clear() = change { it.copy(px = IntArray(w * h)) }

    private var before: IntArray? = null
    private var cover = FloatArray(0)
    private var box = intArrayOf(w, h, -1, -1)

    fun begin() { before = layers[active].px.copyOf(); cover = FloatArray(w * h); box = intArrayOf(w, h, -1, -1) }

    /** Cap bundar di sepanjang segmen; opacity berlaku per goresan, tidak menumpuk. */
    fun stroke(x0: Float, y0: Float, x1: Float, y1: Float, radius: Float, color: Int, opacity: Float, erase: Boolean) {
        val old = before ?: return
        val px = layers[active].px
        val steps = max(1, (hypot(x1 - x0, y1 - y0) / max(1f, radius / 3)).toInt())
        for (s in 0..steps) {
            val cx = x0 + (x1 - x0) * s / steps
            val cy = y0 + (y1 - y0) * s / steps
            for (y in max(0, (cy - radius - 1).toInt())..min(h - 1, (cy + radius + 1).toInt()))
                for (x in max(0, (cx - radius - 1).toInt())..min(w - 1, (cx + radius + 1).toInt())) {
                    val c = (radius + .5f - hypot(x - cx, y - cy)).coerceIn(0f, 1f)
                    val i = y * w + x
                    if (c <= cover[i]) continue
                    cover[i] = c
                    px[i] = if (erase) withAlpha(old[i], ((old[i] ushr 24) * (1 - c * opacity)).roundToInt())
                        else mix(old[i], color, c * opacity, Blend.NORMAL)
                    grow(x, y)
                }
        }
    }

    private fun grow(x: Int, y: Int) {
        box[0] = min(box[0], x); box[1] = min(box[1], y); box[2] = max(box[2], x); box[3] = max(box[3], y)
    }

    /** Kembalikan goresan berjalan ke awal (pratinjau bentuk). */
    fun restore() {
        before?.copyInto(layers[active].px)
        cover.fill(0f)
    }

    /** Batalkan goresan berjalan tanpa masuk riwayat. */
    fun cancel() {
        restore()
        before = null
    }

    /** Simpan hanya persegi yang berubah. */
    fun end() {
        val old = before ?: return
        before = null
        val (l, t, r, b) = box
        if (r < 0) return
        val px = layers[active].px
        val bw = r - l + 1
        fun cut(src: IntArray) = IntArray(bw * (b - t + 1)).also { for (y in t..b) src.copyInto(it, (y - t) * bw, y * w + l, y * w + r + 1) }
        fun put(data: IntArray) { for (y in t..b) data.copyInto(px, y * w + l, (y - t) * bw, (y - t + 1) * bw) }
        val a = cut(old); val z = cut(px)
        push(Step({ put(a) }, { put(z) }))
    }

    /** Bucket fill 4 arah pada layer aktif, warna sama persis atau mendekati. */
    fun fill(x: Int, y: Int, color: Int, tolerance: Int = 32) {
        if (x !in 0 until w || y !in 0 until h) return
        begin()
        val px = layers[active].px
        val target = px[y * w + x]
        fun near(p: Int) = (0..24 step 8).all { abs((p ushr it and 255) - (target ushr it and 255)) <= tolerance }
        val seen = BooleanArray(w * h)
        val queue = IntArray(w * h)
        var head = 0; var tail = 0
        fun visit(i: Int) { if (!seen[i] && near(px[i])) { seen[i] = true; queue[tail++] = i } }
        visit(y * w + x)
        while (head < tail) {
            val i = queue[head++]
            val cx = i % w; val cy = i / w
            if (cx > 0) visit(i - 1)
            if (cx < w - 1) visit(i + 1)
            if (cy > 0) visit(i - w)
            if (cy < h - 1) visit(i + w)
            px[i] = color
            grow(cx, cy)
        }
        end()
    }

    /** Ratakan layer terlihat pada satu piksel; [base] 0 = transparan. */
    fun pixel(i: Int, base: Int = 0): Int {
        var out = base
        for (l in layers) if (l.visible) out = mix(out, l.px[i], l.opacity, l.blend)
        return out
    }

    companion object {
        const val MAX_LAYERS = 8
        const val MAX_SIDE = 2048
        fun withAlpha(c: Int, a: Int) = (c and 0xFFFFFF) or (a.coerceIn(0, 255) shl 24)

        fun mix(dst: Int, src: Int, opacity: Float, blend: Blend): Int {
            val sa = (src ushr 24) / 255f * opacity
            if (sa <= 0f) return dst
            val da = (dst ushr 24) / 255f
            val oa = sa + da * (1 - sa)
            var out = (oa * 255).roundToInt() shl 24
            for (shift in 0..16 step 8) {
                val s = (src ushr shift and 255) / 255f
                val d = (dst ushr shift and 255) / 255f
                val f = when (blend) {
                    Blend.NORMAL -> s
                    Blend.MULTIPLY -> s * d
                    Blend.SCREEN -> s + d - s * d
                    Blend.OVERLAY -> if (d <= .5f) 2 * s * d else 1 - 2 * (1 - s) * (1 - d)
                }
                val c = (sa * ((1 - da) * s + da * f) + (1 - sa) * da * d) / oa
                out = out or ((c * 255).roundToInt().coerceIn(0, 255) shl shift)
            }
            return out
        }
    }
}
