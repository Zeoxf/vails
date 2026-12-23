package com.vails.features.editor

import com.vails.contract.EditorPresets
import com.vails.contract.VailsFiles

/** Inspector stack efek; dipakai Simple (tab Efek) dan Studio (tab Effects, [add] mati karena ada library). */
object FxPanel {
    fun build(ui: EditorUi, host: EditorHost, add: Boolean = true) {
        val session = host.session
        if (session.isTimed && !session.hasVideo) return
        val s = session.engine.state
        val now = session.timeMs
        if (add) ui.chips(FxStack.TYPES.map { (type, label) -> Chip("+ $label") { host.edit(FxStack.add(s, type)) } })
        val packed = EditorPresets.loadEffects(VailsFiles.packsDir(ui.context))
        if (add && packed.isNotEmpty()) {
            ui.text("Efek dari paket")
            ui.chips(packed.map { p ->
                Chip(p.label) {
                    if (s.fx.size + p.stack.size > FxStack.MAX) host.say("stack penuh")
                    else host.edit(s.copy(fx = s.fx + p.stack.map { (type, amount) -> Fx(type, amount) }))
                }
            })
        }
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
            ui.text(FxStack.range(fx.type) + when {
                !session.isTimed -> ""
                fx.keys.isEmpty() -> " · keyframe tersedia"
                else -> " · ${fx.keys.size} keyframe"
            })
            ui.compactSlider("Kekuatan", 0f, 1f, fx.amountAt(now), { if (fx.type == "hue") "${FxStack.degrees(it).toInt()}°" else "${(it * 100).toInt()}%" }, { host.preview(amount(it)) }) {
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
        if (s.fx.any { it.on }) ui.chips(
            Chip("Sebelum (tanpa efek)") { host.preview(s.copy(fx = emptyList())) },
            Chip("Sesudah") { host.preview(s) },
        )
    }
}
