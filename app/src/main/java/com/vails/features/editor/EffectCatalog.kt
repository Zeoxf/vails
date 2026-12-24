package com.vails.features.editor

import com.vails.contract.PackEffect
import java.io.File

enum class EffectCategory(val label: String) {
    BASIC("Basic"), BLUR("Blur"), LIGHT("Light"), COLOR("Color"), MOTION("Motion"), DISTORTION("Distortion"),
    FILM("Film"), TEXTURE("Texture"), COMPOSITING("Compositing"), SHARPEN("Sharpen"), STYLIZE("Stylize"), TRANSITION("Transition")
}

/**
 * Efek katalog. [filter], [vignette], atau [fx] menunjuk kemampuan engine; [stack] = efek paket
 * (susunan efek bawaan). Semuanya kosong = belum dibuat.
 */
data class Effect(val id: String, val label: String, val category: EffectCategory,
                  val filter: String? = null, val vignette: Boolean = false, val fx: String? = null,
                  val stack: List<Pair<String, Float>> = emptyList(), val source: String = "Bawaan",
                  val preview: File? = null) {
    val available get() = filter != null || vignette || fx != null || stack.isNotEmpty()

    fun isOn(s: EditState) = when {
        vignette -> s.vignette
        fx != null -> s.fx.any { it.type == fx }
        else -> filter != null && s.filter == filter
    }

    /** Pasang atau lepas; efek paket hanya menambah. Engine hanya mendukung satu filter warna sekaligus. */
    fun toggle(s: EditState): EditState = when {
        vignette -> s.copy(vignette = !s.vignette)
        filter != null -> s.copy(filter = if (s.filter == filter) "none" else filter)
        fx != null -> if (isOn(s)) s.copy(fx = s.fx.filter { it.type != fx }) else FxStack.add(s, fx)
        stack.isNotEmpty() ->
            if (s.fx.size + stack.size > FxStack.MAX) s else s.copy(fx = s.fx + stack.map { (type, amount) -> Fx(type, amount) })
        else -> s
    }
}

object EffectCatalog {
    private val EXTRA = ExtraFx.TYPES.map { (id, label) -> Effect(id, label, ExtraFx.category(id), fx = id) }

    private val PRO = ProFx.DEFS.map { (id, d) -> Effect(id, d.label, d.category, fx = id) }

    val ALL = listOf(
        Effect("mono", "Mono", EffectCategory.BASIC, filter = "mono"),
        Effect("sepia", "Sepia", EffectCategory.FILM, filter = "sepia"),
        Effect("fade", "Fade", EffectCategory.FILM, filter = "fade"),
        Effect("invert", "Negatif", EffectCategory.BASIC, filter = "invert"),
        Effect("vignette", "Vignette", EffectCategory.LIGHT, vignette = true),
        Effect("gaussian_blur", "Gaussian Blur", EffectCategory.BLUR, fx = FxStack.BLUR),
        Effect("motion_blur", "Motion Blur", EffectCategory.MOTION, fx = "motion"),
        Effect("glow", "Glow", EffectCategory.LIGHT, fx = "glow"),
        Effect("lens_flare", "Lens Flare", EffectCategory.LIGHT, fx = "flare"),
        Effect("pixelate", "Pixelate", EffectCategory.STYLIZE, fx = "pixel"),
        Effect("lens", "Distorsi Lensa", EffectCategory.DISTORTION, fx = "lens"),
        Effect("grain", "Film Grain", EffectCategory.TEXTURE, fx = "grain"),
        Effect("hue", "Hue", EffectCategory.COLOR, fx = "hue"),
        Effect("transition", "Transisi antarklip", EffectCategory.TRANSITION),
        Effect("sharpen", "Sharpen", EffectCategory.SHARPEN, fx = FxStack.SHARPEN),
    ) + EXTRA + PRO

    /** Efek aktif menurut urutan render (warna dulu, vignette terakhir); urutan ini tetap. */
    fun stack(s: EditState) = ALL.filter { it.fx == null && it.isOn(s) }.sortedBy { it.vignette }

    private const val RECENT_MAX = 4

    /** Riwayat efek disimpan sebagai id dipisah koma, terbaru di depan. */
    fun recent(history: String, items: List<Effect> = ALL) =
        history.split(',').mapNotNull { id -> items.firstOrNull { it.id == id && it.available } }

    fun remember(history: String, id: String) =
        (listOf(id) + history.split(',').filter { it.isNotEmpty() && it != id }).take(RECENT_MAX).joinToString(",")

    /** Favorit di depan, urutan katalog dipertahankan. */
    fun sorted(favorites: Set<String>, items: List<Effect> = ALL) = items.filter { it.available }.sortedBy { it.id !in favorites }

    const val FAVORITES = "FAVORITES"

    /** Efek bawaan ditambah efek paket; kategori paket mengikuti langkah pertamanya. */
    fun library(packed: List<PackEffect>) = ALL.filter { it.available } + packed.map { p ->
        Effect("pack:${p.pack}/${p.id}", p.label, ALL.first { it.fx == p.stack.first().first }.category,
            stack = p.stack, source = "Paket ${p.pack}", preview = p.preview)
    }

    /** Setiap kata harus ada pada nama, kategori, atau sumber; kosong = semua. */
    fun search(items: List<Effect>, query: String): List<Effect> {
        val words = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return items.filter { e ->
            val text = "${e.label} ${e.category.label} ${e.source}"
            words.all { text.contains(it, ignoreCase = true) }
        }
    }

    /** [selection] kosong = semua, [FAVORITES], atau nama [EffectCategory]. */
    fun filtered(items: List<Effect>, selection: String, favorites: Set<String>) = sorted(favorites, items).filter {
        selection.isEmpty() || (if (selection == FAVORITES) it.id in favorites else it.category.name == selection)
    }
}
