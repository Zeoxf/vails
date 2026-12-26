package com.vails.features.editor

import android.graphics.Bitmap
import android.graphics.Color
import androidx.media3.common.Effect
import androidx.media3.effect.SingleColorLut

/**
 * Satu pintu untuk SEMUA efek, dipilih otomatis:
 * 1. punya shader  -> GPU;
 * 2. hanya mengubah warna per piksel -> dipanggang jadi LUT (GPU, hasil sama dengan CPU);
 * 3. selain itu -> CPU per frame, hanya saat ekspor.
 * Efek baru tidak perlu didaftarkan di sini.
 */
class FxRouter(private val bake: (Bitmap, EditState, Long) -> Bitmap) {
    private val cache = HashMap<Fx, Effect?>()

    /** Nama efek yang jatuh ke CPU pada panggilan build() terakhir. */
    var slow: List<String> = emptyList()
        private set

    /** null = ada efek CPU sementara [allowCpu] tidak diizinkan (preview memakai LivePreview). */
    fun build(context: android.content.Context, state: EditState, allowCpu: Boolean,
              clock: (() -> Long)? = null): List<Effect>? {
        val out = ArrayList<Effect>()
        val cpu = ArrayList<String>()
        for (item in state.fx.filter { it.on }) {
            val shader = if (item.animated) emptyList() else ShaderFx.chain(listOf(item), state.inMs)
            if (shader.isNotEmpty()) { out.addAll(shader); continue }
            val lut = if (item.animated) null else lut(item)
            if (lut != null) { out.add(lut); continue }
            if (!allowCpu) return null
            cpu.add(item.label)
            out.add(CpuFx(context.applicationContext, EditState(inMs = state.inMs, fx = listOf(item)), clock))
        }
        slow = cpu
        return out
    }

    private fun lut(item: Fx): Effect? {
        if (cache.containsKey(item)) return cache[item]
        val result = runCatching { probe(item) }.getOrNull()
        cache[item] = result
        return result
    }

    /** Uji: warna yang sama di posisi dan waktu berbeda harus menghasilkan warna yang sama. */
    private fun probe(item: Fx): Effect? {
        val n = LEVELS
        val colors = n * n * n
        val side = n * n
        val total = side * side
        fun level(i: Int) = i * 255 / (n - 1)
        val source = IntArray(total) { val c = it % colors; Color.rgb(level(c % n), level(c / n % n), level(c / (n * n))) }
        fun spot(i: Int) = (i * 7919L % total).toInt()
        val shuffled = IntArray(total).also { for (i in 0 until total) it[spot(i)] = source[i] }
        val state = EditState(fx = listOf(item))
        fun run(px: IntArray, time: Long): IntArray {
            val out = bake(Bitmap.createBitmap(px, side, side, Bitmap.Config.ARGB_8888).copy(Bitmap.Config.ARGB_8888, true), state, time)
            check(out.width == side && out.height == side)
            return IntArray(total).also { out.getPixels(it, 0, side, 0, 0, side, side) }
        }
        fun close(a: Int, b: Int) = kotlin.math.abs(Color.red(a) - Color.red(b)) <= 2 &&
            kotlin.math.abs(Color.green(a) - Color.green(b)) <= 2 && kotlin.math.abs(Color.blue(a) - Color.blue(b)) <= 2
        val first = run(source, 0)
        val moved = run(shuffled, 0)
        if ((0 until total).any { !close(first[it], moved[spot(it)]) }) return null
        val later = run(source, 370)
        if ((0 until total).any { !close(first[it], later[it]) }) return null
        return SingleColorLut.createFromCube(Array(n) { r -> Array(n) { g -> IntArray(n) { b -> first[r + g * n + b * n * n] } } })
    }

    private companion object { const val LEVELS = 17 }
}
