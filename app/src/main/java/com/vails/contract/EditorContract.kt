package com.vails.contract

enum class EditorFeature {
    FILTER, ADJUST, EFFECT, CROP_TRIM,
    MULTITRACK, LAYER, KEYFRAME, CURVE, PROJECT,
    GRADING, AUDIO_MASTER, BLEND_MASK, EXPORT_PROFILE, PRESET_PACK,
}

enum class EditorTier(val label: String, val features: Set<EditorFeature>) {
    SIMPLE("Simple", setOf(EditorFeature.FILTER, EditorFeature.ADJUST, EditorFeature.EFFECT, EditorFeature.CROP_TRIM)),
    TIMELINE("Timeline", setOf(EditorFeature.MULTITRACK, EditorFeature.LAYER, EditorFeature.KEYFRAME, EditorFeature.CURVE, EditorFeature.PROJECT)),
    STUDIO("Studio", setOf(EditorFeature.GRADING, EditorFeature.AUDIO_MASTER, EditorFeature.BLEND_MASK, EditorFeature.EXPORT_PROFILE, EditorFeature.PRESET_PACK)),
}

/** Hasil gabungan semua sumber kapabilitas. */
data class EditorProfile(val tiers: Set<EditorTier>, val features: Set<EditorFeature>) {
    fun has(f: EditorFeature) = f in features
}

object EditorCapabilities {
    /** Param [ModulePayload]: daftar tier dipisah koma, mis. "TIMELINE,STUDIO". */
    const val PARAM_TIERS = "editorTiers"
    /** Tier yang langsung dibuka: BASIC (alias SIMPLE), TIMELINE, atau STUDIO. */
    const val PARAM_TIER = "editorTier"

    const val BASIC_ENABLED = true
    const val TIMELINE_ENABLED = true
    const val STUDIO_ENABLED = true

    private val builtIn: List<EditorTier> = listOfNotNull(
        EditorTier.SIMPLE.takeIf { BASIC_ENABLED },
        EditorTier.TIMELINE.takeIf { TIMELINE_ENABLED },
        EditorTier.STUDIO.takeIf { STUDIO_ENABLED },
    )

    /** null = nama tidak dikenal atau kosong. */
    fun parseTier(name: String?): EditorTier? = name?.trim().let { n ->
        if (n.equals("BASIC", true)) EditorTier.SIMPLE
        else EditorTier.values().firstOrNull { it.name.equals(n, true) }
    }

    /** Tanpa permintaan: tier sekarang dipertahankan. Permintaan tidak valid atau terkunci: SIMPLE. */
    fun requested(name: String?, current: EditorTier, open: Set<EditorTier>): EditorTier =
        if (name.isNullOrBlank()) current else fallback(parseTier(name), open)

    /** Tier bawaan ditambah semua sumber (modul/pack aktif); SIMPLE selalu ada, nama asing diabaikan. */
    fun effectiveTiers(vararg sources: Collection<String>): Set<EditorTier> =
        sources.flatMap { it }.mapNotNull { n -> EditorTier.values().firstOrNull { it.name.equals(n.trim(), true) } }
            .plus(builtIn).plus(EditorTier.SIMPLE).toSortedSet()

    fun effectiveCapabilities(tiers: Set<EditorTier>): Set<EditorFeature> =
        (tiers + EditorTier.SIMPLE).flatMap { it.features }.toSet()

    fun resolve(vararg sources: Collection<String>): EditorProfile =
        effectiveTiers(*sources).let { EditorProfile(it, effectiveCapabilities(it)) }

    /** Tier yang diminta bila terbuka, selain itu SIMPLE. */
    fun fallback(wanted: EditorTier?, open: Set<EditorTier>): EditorTier =
        wanted?.takeIf { it in open } ?: EditorTier.SIMPLE
}

/** Profil ekspor Studio. [maxSide]/[videoHeight] 0 = tidak diperkecil. */
data class ExportProfile(
    val id: String, val label: String, val mime: String, val ext: String,
    val maxSide: Int, val quality: Int, val videoBitrate: String, val videoHeight: Int,
) {
    /** Ukuran hasil foto; rasio dijaga, tidak pernah diperbesar. */
    fun fit(w: Int, h: Int): Pair<Int, Int> {
        val long = maxOf(w, h)
        if (maxSide <= 0 || long <= maxSide) return w to h
        return maxOf(1, w * maxSide / long) to maxOf(1, h * maxSide / long)
    }
}

object ExportProfiles {
    val DEFAULT = ExportProfile("standard", "Standar JPEG", "image/jpeg", "jpg", 0, 92, "5M", 0)
    val ALL = listOf(
        DEFAULT,
        ExportProfile("social", "Sosial 1080", "image/jpeg", "jpg", 1080, 88, "4M", 1080),
        ExportProfile("web", "Web 720", "image/jpeg", "jpg", 1280, 80, "2M", 720),
        ExportProfile("lossless", "PNG / bitrate tinggi", "image/png", "png", 0, 100, "10M", 0),
    )

    fun byId(id: String?) = ALL.firstOrNull { it.id == id } ?: DEFAULT
}

/** Tujuan commit hasil edit; diisi core, sehingga fitur tidak mengimpor AssetIndex. */
fun interface AssetSink {
    fun add(asset: MediaAsset)
}

/** Titipan berkas dari handoff; diambil sekali oleh stage Editor. */
object EditorInbox {
    const val EXTRA_SHOW = "com.vails.extra.SHOW_MODULE"
    @Volatile var uri: String? = null
    /** Nilai [EditorCapabilities.PARAM_TIERS] dari pemanggil; diambil sekali oleh stage. */
    @Volatile var tiers: String? = null
    /** Nilai [EditorCapabilities.PARAM_TIER]; diambil sekali oleh stage. */
    @Volatile var tier: String? = null
}
