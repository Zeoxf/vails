package com.vails.features.editor

import android.net.Uri
import com.vails.contract.EditorFeature
import com.vails.contract.EditorPresets
import com.vails.contract.EditorProfile
import com.vails.contract.ExportProfiles
import com.vails.contract.VailsFiles

/** Studio: grading/LUT, preset paket, blend/mask, meter & mastering audio, profil ekspor. */
object StudioPanel {
    fun build(ui: EditorUi, host: EditorHost, caps: EditorProfile) {
        val session = host.session
        val s = session.engine.state

        if (caps.has(EditorFeature.GRADING)) {
            ui.text("Color / LUT")
            ui.chips(listOf("none" to "Netral", "warm" to "Warm", "cool" to "Cool")
                .map { (id, label) -> Chip(label, s.grade == id) { host.edit(s.copy(grade = id)) } })
            ui.chips(Chip("Impor LUT .cube", s.lut.isNotEmpty()) { host.pick(Pick.LUT) }, Chip("Lepas LUT") { host.edit(s.copy(lut = "")) })
        }
        if (caps.has(EditorFeature.PRESET_PACK)) {
            val presets = EditorPresets.load(VailsFiles.packsDir(ui.context))
            ui.text(if (presets.isEmpty()) "Preset paket: belum ada paket terpasang" else "Preset paket")
            if (presets.isNotEmpty()) ui.chips(presets.map { p ->
                Chip(p.label) {
                    host.edit(s.copy(exposure = p.exposure, contrast = p.contrast, saturation = p.saturation,
                        filter = p.filter, grade = p.grade, vignette = p.vignette,
                        lut = p.lut?.let { Uri.fromFile(it).toString() } ?: ""))
                }
            })
        }
        if (caps.has(EditorFeature.BLEND_MASK)) {
            ui.text("Blend / Mask")
            ui.chips(
                listOf(Chip("Overlay foto", s.overlay.isNotEmpty()) { host.pick(Pick.OVERLAY) }) +
                    listOf("normal" to "Normal", "multiply" to "Multiply", "screen" to "Screen")
                        .map { (id, label) -> Chip(label, s.blend == id) { host.edit(s.copy(blend = id)) } } +
                    Chip("Lepas") { host.edit(s.copy(overlay = "")) },
            )
            ui.chips(listOf("none" to "Tanpa mask", "circle" to "Lingkaran", "left" to "Gradasi kiri", "top" to "Gradasi atas")
                .map { (id, label) -> Chip(label, s.mask == id) { host.edit(s.copy(mask = id)) } })
            ui.slider("Opasitas", 0f, 1f, s.opacity, { "${(it * 100).toInt()}%" }, { host.preview(s.copy(opacity = it)) }) {
                host.edit(s.copy(opacity = it))
            }
        }
        if (caps.has(EditorFeature.AUDIO_MASTER) && session.isTimed) {
            ui.text("Audio meter & mastering")
            session.meter?.let { ui.view(MeterView(ui.context, it), 110) }
            ui.chips(
                Chip("Analisis level") { session.analyze { host.rebuild() } },
                Chip("Master WAV") { session.master(0) },
                Chip("Master + fade 2 dtk") { session.master(2000) },
            )
        }
        if (caps.has(EditorFeature.EXPORT_PROFILE)) {
            ui.text("Profil ekspor")
            val profiles = ExportProfiles.ALL + EditorPresets.loadExportProfiles(VailsFiles.packsDir(ui.context))
            ui.chips(profiles.map { p -> Chip(p.label, session.profile == p) { session.profile = p; host.rebuild() } })
            if (session.isTimed) ui.chips(Chip("Render video (${session.profile.videoBitrate})") { session.renderVideo() })
        }
    }
}
