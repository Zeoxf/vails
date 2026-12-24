package com.vails.features.editor

enum class ParamType { FLOAT }

/** Metadata satu parameter efek. [step] dan rentang dalam nilai engine; [unit] untuk tampilan. */
data class FxParam(val id: String, val name: String, val label: String, val type: ParamType, val default: Float,
                   val min: Float, val max: Float, val step: Float, val unit: String = "", val keyframable: Boolean = true) {
    fun clean(v: Float) = if (v.isNaN()) default else (min + Math.round((v.coerceIn(min, max) - min) / step) * step).coerceIn(min, max)
}

data class ParamValue(val value: Float, val keys: List<Keyframe> = emptyList())

/**
 * Parameter tambahan di luar parameter utama ([Fx.amount]). Daftarkan hanya yang sudah
 * diterapkan preview DAN ekspor.
 */
object FxParams {
    val BLEND = FxParam("blend", "Blend", "Blend", ParamType.FLOAT, 1f, 0f, 1f, .01f, "%")
    val GLOW_RADIUS = FxParam("radius", "Radius", "Radius", ParamType.FLOAT, .5f, 0f, 1f, .01f, "%")
    /** Posisi cahaya Lens Flare (pecahan lebar/tinggi); diam, tanpa keyframe. */
    val FLARE_X = FxParam("x", "Posisi X", "Posisi X", ParamType.FLOAT, .3f, 0f, 1f, .01f, "%", keyframable = false)
    val FLARE_Y = FxParam("y", "Posisi Y", "Posisi Y", ParamType.FLOAT, .3f, 0f, 1f, .01f, "%", keyframable = false)
    private val extras = mapOf(FxStack.BLUR to listOf(BLEND), "glow" to listOf(GLOW_RADIUS), "flare" to listOf(FLARE_X, FLARE_Y))
    fun extras(type: String) = extras[type].orEmpty()

    /** Parameter utama: disimpan di [Fx.amount] agar proyek lama tetap terbaca. */
    fun primary(type: String) = FxStack.param(type).let {
        FxParam(if (type == FxStack.BLUR) "radius" else "amount", it.label, it.label, ParamType.FLOAT, .5f, 0f, 1f, .001f)
    }
    fun all(type: String) = listOf(primary(type)) + extras(type)
}
