package com.vails.contract

enum class EditorFeature { FILTER, ADJUST, EFFECT, CROP_TRIM, MULTITRACK, KEYFRAME, PROJECT, GRADING, EXPORT_PROFILE }

enum class EditorTier(val label: String, val features: Set<EditorFeature>) {
    SIMPLE("Simple", setOf(EditorFeature.FILTER, EditorFeature.ADJUST, EditorFeature.EFFECT, EditorFeature.CROP_TRIM)),
    TIMELINE("Timeline", setOf(EditorFeature.MULTITRACK, EditorFeature.KEYFRAME, EditorFeature.PROJECT)),
    STUDIO("Studio", setOf(EditorFeature.GRADING, EditorFeature.EXPORT_PROFILE)),
}

object EditorCapabilities {
    const val PARAM_TIERS = "editorTiers"

    /** Gabungan aditif semua sumber (modul/pack aktif); SIMPLE selalu ada, nama asing diabaikan. */
    fun effectiveTiers(vararg sources: Collection<String>): Set<EditorTier> =
        sources.flatMap { it }.mapNotNull { n -> EditorTier.values().firstOrNull { it.name.equals(n.trim(), true) } }
            .plus(EditorTier.SIMPLE).toSortedSet()

    fun effectiveCapabilities(tiers: Set<EditorTier>): Set<EditorFeature> =
        (tiers + EditorTier.SIMPLE).flatMap { it.features }.toSet()
}

/** Tujuan commit hasil edit; diisi core, sehingga fitur tidak mengimpor AssetIndex. */
fun interface AssetSink {
    fun add(asset: MediaAsset)
}

/** Titipan berkas dari handoff; diambil sekali oleh stage Editor. */
object EditorInbox {
    const val EXTRA_SHOW = "com.vails.extra.SHOW_MODULE"
    @Volatile var uri: String? = null
}
