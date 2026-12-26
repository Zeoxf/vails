package com.vails.features.editor

/** Satu langkah render foto. Urutan daftar = urutan eksekusi. */
sealed class RenderNode {
    data class Transform(val rotation: Int, val crop: String) : RenderNode()
    data class Color(val timeMs: Long) : RenderNode()
    data class Lut(val uri: String) : RenderNode()
    data class Overlay(val uri: String, val opacity: Float, val blend: String, val mask: String) : RenderNode()
    data class Effect(val fx: Fx, val amount: Float, val blend: Float = 1f, val radius: Float = .5f, val values: Map<String, Float> = emptyMap()) : RenderNode()
    object Vignette : RenderNode()
}

/** Dipakai bersama oleh preview dan ekspor, sehingga hasilnya tidak mungkin berbeda urutan. */
object RenderGraph {
    fun build(s: EditState, timeMs: Long): List<RenderNode> = listOfNotNull<RenderNode>(
        RenderNode.Transform(s.rotation, s.crop),
        RenderNode.Color(timeMs),
        s.lut.takeIf { it.isNotEmpty() }?.let { RenderNode.Lut(it) },
    ) + s.fx.filter { it.on }.map { RenderNode.Effect(it, it.amountAt(timeMs), it.blendAt(timeMs), it.radiusAt(timeMs), values = it.valuesAt(timeMs) + (
        // Waktu yang sama dengan T saat ekspor: dihitung dari awal trim.
        if (it.type in TimeFx.IDS || it.type == "datamosh") mapOf("t" to (timeMs - s.inMs).coerceAtLeast(0) / 1000f) else emptyMap())) } + listOfNotNull(
        s.overlay.takeIf { it.isNotEmpty() }?.let { RenderNode.Overlay(it, s.opacity, s.blend, s.mask) },
        RenderNode.Vignette.takeIf { s.vignette },
    )
}
