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
        val art = { ui.context.getDrawable(com.vails.core.R.drawable.ic_sparkles)?.mutate() }
        val packed = if (add) EditorPresets.loadEffects(VailsFiles.packsDir(ui.context)) else emptyList()
        if (add) {
            ui.header("Tambah efek")
            ui.tiles(FxStack.TYPES.map { (type, label) ->
                Tile(label, s.fx.any { it.type == type }, art()) { host.edit(FxStack.add(s, type)) }
            } + packed.map { p ->
                Tile("${p.label} (paket)", art = art()) {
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
            val format = FxStack.param(fx.type).format
            val primary = FxParams.primary(fx.type)
            FxParams.all(fx.type).forEach { p ->
                val main = p.id == primary.id
                fun next(v: Float) = if (main) amount(p.clean(v)) else set(fx.with(p, v, now))
                ui.adjust(p.label, p.min, p.max, if (main) fx.amountAt(now) else fx.paramAt(p, now), p.default,
                    if (main) format else { v -> "${Math.round(v * 100)}${p.unit}" },
                    { host.preview(next(it)) }) { host.edit(next(it)) }
                if (session.isTimed && p.keyframable) {
                    val count = fx.keysOf(p).size
                    ui.chips(
                        Chip("+ Key ${p.label}") { host.edit(set(fx.key(p, now))) },
                        Chip("Hapus key ${p.label} ($count)") { host.edit(set(fx.unkey(p, now))) },
                    )
                }
            }
        }
        if (s.fx.any { it.on }) ui.chips(
            Chip("Sebelum (tanpa efek)") { host.preview(s.copy(fx = emptyList())) },
            Chip("Sesudah") { host.preview(s) },
        )
    }
}
