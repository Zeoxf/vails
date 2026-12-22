package com.vails.core.viewer.stage

import com.vails.contract.TimeFormat
import com.vails.core.R

/** Label dan chip bersama yang dipakai semua renderer. */
internal object DockLabels {
    fun note(timed: Boolean, positionMs: Long): String =
        if (timed) "+ Note @ " + TimeFormat.clock(positionMs) else "+ Note"

    /** Chip "edit cepat": satu per catatan yang di-pin untuk aset ini (maks 4 agar baris tidak melebar). */
    fun pins(pinned: List<PinnedNote>, ctx: StageContext): List<DockChip> =
        pinned.take(4).map { p ->
            val stamp = p.timestampMs?.let { TimeFormat.clock(it) + " " } ?: ""
            val title = (if (ctx.redacted) "" else p.title).ifBlank { "Catatan" }.let { if (it.length > 14) it.take(13) + "…" else it }
            DockChip("pin:" + p.id, iconRes = R.drawable.ic_pin, label = stamp + title, description = if (ctx.redacted) "Catatan pin" else "Catatan pin: " + p.title) { ctx.openPinned(p) }
        }
}
