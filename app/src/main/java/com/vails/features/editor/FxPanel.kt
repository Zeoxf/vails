package com.vails.features.editor

import com.vails.contract.EditorPresets
import com.vails.contract.VailsFiles

/** Inspector stack efek; dipakai Simple (tab Efek) dan Studio (tab Effects, [add] mati karena ada library). */
object FxPanel {
    /** Kartu efek yang terbuka; di luar rentang berarti efek terakhir. */
    private var open = -1
    private val SWATCHES = listOf("Hitam" to 0, "Putih" to 0xFFFFFF, "Merah" to 0xE04040, "Jingga" to 0xFFB060,
        "Hijau" to 0x40C070, "Teal" to 0x20A0A0, "Biru" to 0x204080, "Ungu" to 0x8050C0)
    fun expanded(open: Int, size: Int) = if (open in 0 until size) open else size - 1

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
            val isOpen = expanded(open, s.fx.size) == i
            ui.section("") {
            ui.cardHeader("${i + 1}. ${fx.label}" + if (fx.on) "" else " (mati)", isOpen, { open = i; host.rebuild() },
                listOf(
                    HeaderAction(if (fx.on) com.vails.core.R.drawable.ic_visibility else com.vails.core.R.drawable.ic_visibility_off,
                        if (fx.on) "Matikan ${fx.label}" else "Aktifkan ${fx.label}") { host.edit(set(fx.copy(on = !fx.on))) },
                    HeaderAction(com.vails.core.R.drawable.ic_close, "Hapus ${fx.label}") { host.edit(FxStack.remove(s, i)) },
                ))
            if (isOpen) {
            ui.chips(
                Chip("▲") { open = (i - 1).coerceAtLeast(0); host.edit(FxStack.move(s, i, -1)) },
                Chip("▼") { open = (i + 1).coerceAtMost(s.fx.lastIndex); host.edit(FxStack.move(s, i, 1)) },
                Chip("Duplikat") { open = i + 1; host.edit(FxStack.duplicate(s, i)) },
                Chip("Reset") { host.edit(set(Fx(fx.type))) },
            )
            // Pintasan kekuatan dengan nama yang sesuai tiap efek.
            val names = when (fx.type) {
                FxStack.BLUR -> listOf("Halus", "Lembut", "Pekat")
                FxStack.SHARPEN -> listOf("Tipis", "Jelas", "Tajam")
                "motion" -> listOf("Pendek", "Sedang", "Panjang")
                "glow" -> listOf("Redup", "Terang", "Menyala")
                "pixel" -> listOf("Kecil", "Sedang", "Besar")
                "grain" -> listOf("Halus", "Film", "Kasar")
                else -> emptyList()
            }
            if (names.isNotEmpty()) ui.bar(names.zip(listOf(.25f, .5f, .8f)).map { (name, v) ->
                Chip(name, kotlin.math.abs(fx.amountAt(now) - v) < .005f) { host.edit(amount(v)) }
            }, "vt:nav")
            val format = FxStack.param(fx.type).format
            val primary = FxParams.primary(fx.type)
            FxParams.all(fx.type).forEach { p ->
                val main = p.id == primary.id
                fun next(v: Float) = if (main) amount(p.clean(v)) else set(fx.with(p, v, now))
                val value = if (main) fx.amountAt(now) else fx.paramAt(p, now)
                fun option(name: String, v: Float) = Chip(name, value == v) { host.edit(next(v)) }
                when (p.type) {
                    ParamType.ENUM -> { ui.text(p.label); ui.chips(p.options.mapIndexed { n, o -> option(o, n.toFloat()) }) }
                    ParamType.BOOL -> ui.chips(Chip(p.label, value > 0f) { host.edit(next(if (value > 0f) 0f else 1f)) })
                    ParamType.COLOR -> { ui.text(p.label); ui.chips(SWATCHES.map { (name, rgb) -> option(name, rgb.toFloat()) }) }
                    else -> ui.adjust(p.label, p.min, p.max, value, p.default, if (main) format else p::show,
                        { host.preview(next(it)) }) { host.edit(next(it)) }
                }
                if (session.isTimed && p.keyframable) {
                    val count = fx.keysOf(p).size
                    ui.chips(
                        Chip("+ Key ${p.label}") { host.edit(set(fx.key(p, now))) },
                        Chip("Hapus key ${p.label} ($count)") { host.edit(set(fx.unkey(p, now))) },
                    )
                }
            }
            }
            }
        }
        if (s.fx.any { it.on }) ui.chips(
            Chip("Sebelum (tanpa efek)") { host.preview(s.copy(fx = emptyList())) },
            Chip("Sesudah") { host.preview(s) },
        )
    }
}
