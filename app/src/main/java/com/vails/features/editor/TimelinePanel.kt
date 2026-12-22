package com.vails.features.editor

import com.vails.contract.TimeFormat

/** Timeline: ruler/track, inspector keyframe & kurva, track audio, slot proyek. */
object TimelinePanel {
    fun build(ui: EditorUi, host: EditorHost) {
        val session = host.session
        val s = session.engine.state
        val timeline = TimelineView(ui.context, session, { host.scrub(it) }, { host.rebuild() })
        ui.view(timeline, 144)

        val now = session.timeMs
        val selected = s.exposureKeys.firstOrNull { it.timeMs == host.selectedKey }
        ui.text("Inspector · scrubber ${TimeFormat.clock(now)} · " +
            (selected?.let { "titik ${TimeFormat.clock(it.timeMs)} = %+.2f (%s)".format(it.value, if (it.ease) "ease" else "linear") }
                ?: "belum ada titik dipilih"), muted = false)
        fun keys(next: List<Keyframe>) = host.edit(s.copy(exposureKeys = next.sortedBy { it.timeMs }))
        ui.slider("Keyframe exposure di scrubber", -.5f, .5f, s.exposureAt(now), { "%+.2f".format(it) }) { v ->
            host.selectedKey = now
            val ease = s.exposureKeys.firstOrNull { it.timeMs == now }?.ease ?: false
            keys(s.exposureKeys.filter { it.timeMs != now } + Keyframe(now, v, ease))
        }
        val curve = CurveView(ui.context, { session.engine.state.exposureKeys }, session.lengthMs) { keys(it) }
        curve.selected = host.selectedKey
        curve.onSelect = { host.selectedKey = it }
        ui.view(curve, 140)
        fun setEase(ease: Boolean) {
            val t = selected?.timeMs ?: return host.say("ketuk titik pada kurva dulu")
            keys(s.exposureKeys.map { if (it.timeMs == t) it.copy(ease = ease) else it })
        }
        ui.chips(
            Chip("Linear", selected?.ease == false) { setEase(false) },
            Chip("Ease", selected?.ease == true) { setEase(true) },
            Chip("Hapus titik") { selected?.let { k -> keys(s.exposureKeys - k) } },
            Chip("Hapus semua") { keys(emptyList()) },
        )

        ui.text("Layer & audio")
        ui.chips(
            Chip("Overlay", s.overlay.isNotEmpty()) { host.pick(Pick.OVERLAY) },
            Chip("Lepas overlay") { host.edit(s.copy(overlay = "")) },
        )
        if (session.isTimed) {
            ui.chips(
                Chip("Track audio 2", s.track2.isNotEmpty()) { host.pick(Pick.TRACK2) },
                Chip("Mulai di scrubber") { host.edit(s.copy(track2OffsetMs = now)) },
                Chip("Lepas audio") { host.edit(s.copy(track2 = "")) },
            )
            ui.slider("Volume track 2", 0f, 1f, s.track2Volume, { "${(it * 100).toInt()}%" }) { host.edit(s.copy(track2Volume = it)) }
            ui.chips(Chip("Campur → WAV") { session.master(0) }, Chip("Render video") { session.renderVideo() })
            ui.trim(host)
        }

        ui.text("Proyek")
        ui.chips((1..3).map { n -> Chip("Slot $n", n == host.slot) { host.slot = n; host.rebuild() } })
        ui.chips(Chip("Simpan proyek") { host.saveProject() }, Chip("Muat proyek") { host.loadProject() })
    }
}
