package com.vails.features.editor

/** Inspector stack efek; dipakai Simple (tab Efek) dan Studio (tab Effects). */
object FxPanel {
    fun build(ui: EditorUi, host: EditorHost) {
        val session = host.session
        if (session.isTimed && !session.hasVideo) return
        val s = session.engine.state
        val now = session.timeMs
        ui.chips(FxStack.TYPES.map { (type, label) -> Chip("+ $label") { host.edit(FxStack.add(s, type)) } })
        s.fx.forEachIndexed { i, fx ->
            fun set(next: Fx) = FxStack.replace(s, i, next)
            fun amount(v: Float) = set(
                if (fx.keys.isEmpty()) fx.copy(amount = v)
                else fx.copy(keys = (fx.keys.filter { it.timeMs != now } + Keyframe(now, v)).sortedBy { it.timeMs }),
            )
            ui.text("${i + 1}. ${fx.label}" + if (fx.on) "" else " (mati)", muted = false)
            ui.chips(
                Chip(if (fx.on) "Aktif" else "Mati", fx.on) { host.edit(set(fx.copy(on = !fx.on))) },
                Chip("▲") { host.edit(FxStack.move(s, i, -1)) },
                Chip("▼") { host.edit(FxStack.move(s, i, 1)) },
                Chip("Duplikat") { host.edit(FxStack.duplicate(s, i)) },
                Chip("Reset") { host.edit(set(Fx(fx.type))) },
                Chip("Hapus") { host.edit(FxStack.remove(s, i)) },
            )
            ui.compactSlider("Kekuatan", 0f, 1f, fx.amountAt(now), { "${(it * 100).toInt()}%" }, { host.preview(amount(it)) }) {
                host.edit(amount(it))
            }
            if (session.isTimed) ui.chips(
                Chip("+ Key di playhead") {
                    val keys = fx.keys.filter { it.timeMs != now } + Keyframe(now, fx.amountAt(now))
                    host.edit(set(fx.copy(keys = keys.sortedBy { it.timeMs })))
                },
                Chip("Hapus key (${fx.keys.size})") { host.edit(set(fx.copy(amount = fx.amountAt(now), keys = emptyList()))) },
            )
        }
        if (s.fx.any { it.on }) ui.chips(Chip("Bandingkan tanpa efek") { host.preview(s.copy(fx = emptyList())) })
    }
}
