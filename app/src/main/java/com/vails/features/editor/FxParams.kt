package com.vails.features.editor

enum class ParamType { FLOAT, INT, BOOL, ENUM, COLOR }

/** Metadata satu parameter efek. [step] dan rentang dalam nilai engine; [unit] untuk tampilan. */
data class FxParam(val id: String, val name: String, val label: String, val type: ParamType, val default: Float,
                   val min: Float, val max: Float, val step: Float, val unit: String = "", val keyframable: Boolean = true,
                   val options: List<String> = emptyList()) {
    fun show(v: Float) = when {
        type == ParamType.INT -> Math.round(v).toString()
        unit == "%" -> "${Math.round(v * 100)}%"
        else -> String.format(java.util.Locale.US, "%.2f", v)
    }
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
    /** Ukuran cahaya Flare; memakai id "radius" agar jalur render yang sama dipakai. */
    val FLARE_SIZE = FxParam("radius", "Ukuran", "Ukuran", ParamType.FLOAT, .5f, .05f, 1f, .01f, "%")
    private val extras = listOf(FxStack.SHARPEN, "motion", "pixel", "lens", "hue").associateWith { listOf(BLEND) } + mapOf(FxStack.BLUR to listOf(BLEND), "glow" to listOf(GLOW_RADIUS), "flare" to listOf(FLARE_SIZE, FLARE_X, FLARE_Y))
    fun extras(type: String) = ProFx.DEFS[type]?.params ?: extras[type].orEmpty()

    /** Parameter utama: disimpan di [Fx.amount] agar proyek lama tetap terbaca. */
    fun primary(type: String) = FxStack.param(type).let {
        FxParam(if (type == FxStack.BLUR) "radius" else "amount", it.label, it.label, ParamType.FLOAT, if (type in ProFx.TYPES) 1f else .5f, 0f, 1f, .001f)
    }
    fun all(type: String) = listOf(primary(type)) + extras(type)
}
