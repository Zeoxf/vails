package com.vails.features.editor

import com.vails.contract.EditorFeature
import com.vails.contract.EditorProfile
import com.vails.contract.TimeFormat

/** Timeline: ruler/track, inspector sesuai layer terpilih, slot proyek. */
object TimelinePanel {
    fun build(ui: EditorUi, host: EditorHost, caps: EditorProfile, pinned: android.widget.LinearLayout) {
        val session = host.session
        ui.header("Timeline", SimplePanel.mediaActions(host))
        val timeline = TimelineView(ui.context, session, { host.scrub(it) }, host.layer, { host.layer = it }, { host.rebuild() },
            host.selectedClip, { host.selectedClip = it }, { old, new ->
            val s = session.engine.state
            host.selectedKey = new
            host.edit(s.copy(
                exposureKeys = s.exposureKeys.retimed(old, new),
                contrastKeys = s.contrastKeys.retimed(old, new),
                saturationKeys = s.saturationKeys.retimed(old, new),
                fx = s.fx.map { f -> f.copy(keys = f.keys.retimed(old, new),
                    params = f.params.mapValues { it.value.copy(keys = it.value.keys.retimed(old, new)) }) },
            ))
        }, moveClip = { from, to ->
            val s = session.engine.state
            host.selectedClip = to
            host.edit(s.copy(clips = TimelineLayer.moved(s.clips, from, to)))
        }, trim = { index, start, delta ->
            val s = session.engine.state
            val c = s.clips.getOrNull(index)
            if (c == null) {
                val end = session.endMs
                host.edit(if (start) s.copy(inMs = (s.inMs + delta).coerceIn(0L, maxOf(0L, end - 100)))
                    else s.copy(outMs = (end + delta).coerceIn(minOf(s.inMs + 100, session.durationMs), session.durationMs)))
            } else {
                val next = if (start) c.copy(inMs = (c.inMs + delta).coerceIn(0L, maxOf(0L, c.outMs - 100)))
                    else c.copy(outMs = (c.outMs + delta).coerceIn(minOf(c.inMs + 100, c.durationMs), c.durationMs))
                host.selectedClip = index
                host.edit(s.copy(clips = s.clips.toMutableList().also { it[index] = next }))
            }
            host.rebuild()
        })
        // Layar tinggi: track disematkan. Layar pendek/landscape: ikut tergulir agar inspector tetap muat.
        if (ui.context.resources.configuration.screenHeightDp >= 640)
            pinned.addView(timeline, android.widget.LinearLayout.LayoutParams(-1, ui.dp(192)))
        else ui.view(timeline, 192)
        ui.bar(listOf(1, 2, 4).map { z -> Chip("Zoom ${z}x", z == TimelineLayer.zoom) { TimelineLayer.zoom = z; host.rebuild() } }, "vt:nav")
        ui.bar(TimelineLayer.values().map { l -> Chip(l.label, l == host.layer) { host.layer = l; host.rebuild() } }, "vt:nav")
        when (host.layer) {
            TimelineLayer.VIDEO -> video(ui, host, pinned)
            TimelineLayer.OVERLAY -> overlay(ui, host)
            TimelineLayer.AUDIO -> audio(ui, host, caps)
        }

        ui.section("Proyek") {
            ui.chips((1..3).map { n -> Chip("Slot $n", n == host.slot) { host.slot = n; host.rebuild() } })
            ui.chips(Chip("Simpan proyek") { host.saveProject() }, Chip("Muat proyek") { host.loadProject() })
        }
    }

    private fun video(ui: EditorUi, host: EditorHost, pinned: android.widget.LinearLayout) {
        val session = host.session
        val s = session.engine.state
        // Trim playhead hanya untuk video utama; di klip, pakai slider Awal/Akhir.
        fun trim(next: () -> EditState) {
            if (s.clips.isNotEmpty() && session.timeMs >= session.endMs) host.say("playhead ada di klip sambungan")
            else host.edit(next())
        }
        if (session.isTimed) ui.bar(listOfNotNull(
            if (session.hasVideo) Chip("✂ Potong") {
                val next = s.splitAt(session.timeMs, session.durationMs, session.source.toString())
                if (next != null) host.edit(next)
                else host.say(if (s.clips.size >= MAX_CLIPS) "maksimal $MAX_CLIPS klip sambungan" else "geser playhead ke tengah klip")
            } else null,
            Chip("Mulai di playhead") { trim { s.withIn(session.timeMs, session.durationMs) } },
            Chip("Akhiri di playhead") { trim { s.withOut(session.timeMs, session.durationMs) } },
        ), into = if (pinned.childCount > 0) pinned else ui.body)
        if (session.hasVideo) ui.section("Inspector klip") { clips(ui, host) }
        ui.section("Keyframe & kurva") { keyframes(ui, host) }
        if (session.isTimed) ui.section("Trim & render") {
            ui.trim(host)
            ui.chips(Chip("Render video") { session.renderVideo() })
        }
    }

    private fun keyframes(ui: EditorUi, host: EditorHost) {
        val session = host.session
        val s = session.engine.state
        val now = session.timeMs
        val param = host.keyParam
        val list = s.keys(param)
        val selected = list.firstOrNull { it.timeMs == host.selectedKey }
        ui.bar(KeyParam.values().map { p -> Chip(p.label, p == param) { host.keyParam = p; host.selectedKey = null; host.rebuild() } }, "vt:nav")
        ui.text("Inspector ${param.label} · scrubber ${TimeFormat.clock(now)} · " +
            (selected?.let { "titik ${TimeFormat.clock(it.timeMs)} = %.2f (%s)".format(it.value, if (it.ease) "ease" else "linear") }
                ?: "belum ada titik dipilih"), muted = false)
        fun keys(next: List<Keyframe>) = host.edit(s.withKeys(param, next))
        ui.slider("${param.label} di scrubber", param.base - .5f, param.base + .5f, s.valueAt(param, now), { "%.2f".format(it) }) { v ->
            host.selectedKey = now
            val ease = list.firstOrNull { it.timeMs == now }?.ease ?: false
            keys(list.filter { it.timeMs != now } + Keyframe(now, v, ease))
        }
        val curve = CurveView(ui.context, { session.engine.state.keys(param) }, session.lengthMs, { keys(it) }, param.base)
        curve.selected = host.selectedKey
        curve.onSelect = { host.selectedKey = it }
        ui.view(curve, 140)
        fun setEase(ease: Boolean) {
            val t = selected?.timeMs ?: return host.say("ketuk titik pada kurva dulu")
            keys(list.map { if (it.timeMs == t) it.copy(ease = ease) else it })
        }
        ui.bar(listOf(
            Chip("Linear", selected?.ease == false) { setEase(false) },
            Chip("Ease", selected?.ease == true) { setEase(true) },
            Chip("Hapus titik") { selected?.let { k -> keys(list - k) } },
            Chip("Hapus semua") { keys(emptyList()) },
        ))
    }

    private fun overlay(ui: EditorUi, host: EditorHost) {
        val s = host.session.engine.state
        val has = s.overlay.isNotEmpty()
        ui.chips(listOf(Chip(if (has) "Ganti overlay" else "Tambah overlay") { host.pick(Pick.OVERLAY) }) +
            if (has) listOf(Chip("Lepas overlay") { host.edit(s.copy(overlay = "")) }) else emptyList())
        if (!has) return
        ui.compactSlider("Opasitas", 0f, 1f, s.opacity, { "${(it * 100).toInt()}%" }, { host.preview(s.copy(opacity = it)) }) {
            host.edit(s.copy(opacity = it))
        }
        ui.text("Blend dan mask ada di Studio · Layers.")
    }

    private fun audio(ui: EditorUi, host: EditorHost, caps: EditorProfile) {
        val session = host.session
        if (!session.isTimed) { ui.text("Buka video atau audio untuk menambah track audio."); return }
        val s = session.engine.state
        val has = s.track2.isNotEmpty()
        ui.chips(listOf(Chip("Track audio 2", has) { host.pick(Pick.TRACK2) }) +
            if (has) listOf(
                Chip("Mulai di scrubber") { host.edit(s.copy(track2OffsetMs = session.timeMs)) },
                Chip("Lepas audio") { host.edit(s.copy(track2 = "")) },
            ) else emptyList())
        if (has) ui.compactSlider("Volume", 0f, 1f, s.track2Volume, { "${(it * 100).toInt()}%" }) { host.edit(s.copy(track2Volume = it)) }
        if (caps.has(EditorFeature.AUDIO_MASTER)) ui.chips(Chip("Campur → WAV") { session.master(0) })
    }

    private fun clips(ui: EditorUi, host: EditorHost) {
        val s = host.session.engine.state
        val list = s.clips
        val index = host.selectedClip.coerceIn(0, maxOf(0, list.size - 1))
        ui.text("Klip sambungan (setelah video utama)")
        ui.chips(list.mapIndexed { i, c ->
            Chip("Klip ${i + 2} · ${TimeFormat.clock(c.lengthMs)}", i == index) { host.selectedClip = i; host.rebuild() }
        } + Chip("+ Tambah klip") { host.pick(Pick.CLIP) })
        val clip = list.getOrNull(index) ?: return
        fun replace(next: Clip) = host.edit(s.copy(clips = list.toMutableList().also { it[index] = next }))
        val length = clip.durationMs.toFloat()
        val clock = { v: Float -> TimeFormat.clock(v.toLong()) }
        ui.compactSlider("Awal", 0f, length, clip.inMs.toFloat(), clock) { replace(clip.copy(inMs = it.toLong().coerceAtMost(clip.outMs - 100).coerceAtLeast(0))) }
        ui.compactSlider("Akhir", 0f, length, clip.outMs.toFloat(), clock) { replace(clip.copy(outMs = it.toLong().coerceAtLeast(clip.inMs + 100))) }
        ui.chips(
            Chip("Majukan") {
                if (index > 0) {
                    host.selectedClip = index - 1
                    host.edit(s.copy(clips = list.toMutableList().also { it.add(index - 1, it.removeAt(index)) }))
                }
            },
            Chip("Hapus klip") { host.edit(s.copy(clips = list.filterIndexed { i, _ -> i != index })) },
        )
    }
}
