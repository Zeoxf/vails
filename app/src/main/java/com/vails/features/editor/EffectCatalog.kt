package com.vails.features.editor

enum class EffectCategory(val label: String) {
    COLOR("Color"), LIGHT("Light"), BLUR("Blur"), SHARPEN("Sharpen"), FILM("Film"), MOTION("Motion"), DISTORTION("Distortion"), TEXTURE("Texture"), TRANSITION("Transition")
}

/** Efek katalog. [filter] atau [vignette] menunjuk kemampuan engine; keduanya kosong = belum dibuat. */
data class Effect(val id: String, val label: String, val category: EffectCategory,
                  val filter: String? = null, val vignette: Boolean = false, val fx: String? = null) {
    val available get() = filter != null || vignette || fx != null

    fun isOn(s: EditState) = when {
        vignette -> s.vignette
        fx != null -> s.fx.any { it.type == fx }
        else -> filter != null && s.filter == filter
    }

    /** Pasang atau lepas. Engine hanya mendukung satu filter warna sekaligus. */
    fun toggle(s: EditState): EditState = when {
        vignette -> s.copy(vignette = !s.vignette)
        filter != null -> s.copy(filter = if (s.filter == filter) "none" else filter)
        fx != null -> if (isOn(s)) s.copy(fx = s.fx.filter { it.type != fx }) else FxStack.add(s, fx)
        else -> s
    }
}

object EffectCatalog {
    val ALL = listOf(
        Effect("mono", "Mono", EffectCategory.COLOR, filter = "mono"),
        Effect("sepia", "Sepia", EffectCategory.FILM, filter = "sepia"),
        Effect("fade", "Fade", EffectCategory.FILM, filter = "fade"),
        Effect("invert", "Negatif", EffectCategory.COLOR, filter = "invert"),
        Effect("vignette", "Vignette", EffectCategory.LIGHT, vignette = true),
        Effect("gaussian_blur", "Gaussian Blur", EffectCategory.BLUR, fx = FxStack.BLUR),
        Effect("motion_blur", "Motion Blur", EffectCategory.MOTION, fx = "motion"),
        Effect("glow", "Glow", EffectCategory.LIGHT, fx = "glow"),
        Effect("lens_flare", "Lens Flare", EffectCategory.LIGHT, fx = "flare"),
        Effect("pixelate", "Pixelate", EffectCategory.DISTORTION, fx = "pixel"),
        Effect("lens", "Distorsi Lensa", EffectCategory.DISTORTION, fx = "lens"),
        Effect("grain", "Film Grain", EffectCategory.TEXTURE, fx = "grain"),
        Effect("hue", "Hue", EffectCategory.COLOR, fx = "hue"),
        Effect("transition", "Transisi antarklip", EffectCategory.TRANSITION),
        Effect("sharpen", "Sharpen", EffectCategory.SHARPEN, fx = FxStack.SHARPEN),
    )

    /** Efek aktif menurut urutan render (warna dulu, vignette terakhir); urutan ini tetap. */
    fun stack(s: EditState) = ALL.filter { it.fx == null && it.isOn(s) }.sortedBy { it.vignette }

    private const val RECENT_MAX = 4

    /** Riwayat efek disimpan sebagai id dipisah koma, terbaru di depan. */
    fun recent(history: String) = history.split(',').mapNotNull { id -> ALL.firstOrNull { it.id == id && it.available } }

    fun remember(history: String, id: String) =
        (listOf(id) + history.split(',').filter { it.isNotEmpty() && it != id }).take(RECENT_MAX).joinToString(",")

    /** Favorit di depan, urutan katalog dipertahankan. */
    fun sorted(favorites: Set<String>) = ALL.filter { it.available }.sortedBy { it.id !in favorites }
}
