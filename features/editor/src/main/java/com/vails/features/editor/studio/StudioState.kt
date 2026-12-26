package com.vails.features.editor.studio

import com.vails.contract.EditorFeature
import com.vails.contract.EditorProfile

enum class StudioSection(val label: String, val needs: EditorFeature) {
    COLOR("Color", EditorFeature.GRADING),
    EFFECTS("Effects", EditorFeature.GRADING),
    LAYERS("Layers", EditorFeature.BLEND_MASK),
    AUDIO("Audio", EditorFeature.AUDIO_MASTER),
    TOOLS("Tools", EditorFeature.EXPORT_PROFILE),
}

enum class InspectorSize(val fraction: Float) {
    COLLAPSED(0f), INTERMEDIATE(.28f), EXPANDED(.48f);
    fun step(up: Boolean) = values()[(ordinal + if (up) 1 else -1).coerceIn(0, 2)]
    fun cycle() = values()[(ordinal + 1) % 3]

    /** Tinggi area gulir (px). Landscape selalu penuh agar navigasi tidak bergeser. */
    fun height(body: Int, landscape: Boolean, limit: Int) = if (landscape) limit else minOf((body * fraction).toInt(), limit)

    companion object {
        /** Batas tinggi area gulir; portrait selalu menyisakan [minCanvas] untuk kanvas. */
        fun limit(body: Int, landscape: Boolean, fixed: Int, minCanvas: Int) =
            (if (landscape) body - fixed else minOf((body * EXPANDED.fraction).toInt(), body - fixed - minCanvas)).coerceAtLeast(0)

        /** Ukuran terdekat dengan porsi tinggi hasil seretan. */
        fun nearest(fraction: Float) = values().minByOrNull { kotlin.math.abs(it.fraction - fraction) }!!
    }
}

/** State tampilan Studio; bukan state edit (itu tetap milik EditorEngine). */
data class StudioState(val section: StudioSection = StudioSection.COLOR, val size: InspectorSize = InspectorSize.INTERMEDIATE) {
    fun encode() = "${section.name}/${size.name}"
    fun sections(caps: EditorProfile) = StudioSection.values().filter { caps.has(it.needs) }

    companion object {
        fun decode(text: String?): StudioState {
            val p = text.orEmpty().split('/')
            return StudioState(
                StudioSection.values().firstOrNull { it.name == if (p[0] == "EXPORT") "TOOLS" else p[0] } ?: StudioSection.COLOR,
                InspectorSize.values().firstOrNull { it.name == p.getOrNull(1) } ?: InspectorSize.INTERMEDIATE,
            )
        }
    }
}
