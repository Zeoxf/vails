package com.vails.features.editor

const val MAX_CLIPS = 6
private const val MIN_PIECE_MS = 100L

/**
 * Belah di posisi ruler [at]. Video utama dipendekkan dan sisanya menjadi klip pertama, sehingga
 * posisi semua bagian (juga keyframe) tidak bergeser. @return null bila tidak bisa dibelah.
 */
fun EditState.splitAt(at: Long, durationMs: Long, source: String): EditState? {
    if (clips.size >= MAX_CLIPS) return null
    val end = if (outMs > 0) outMs else durationMs
    if (at < end) {
        if (at - inMs < MIN_PIECE_MS || end - at < MIN_PIECE_MS) return null
        return copy(outMs = at, clips = listOf(Clip(source, durationMs, at, end)) + clips)
    }
    var rest = at - end
    clips.forEachIndexed { i, c ->
        if (rest < c.lengthMs) {
            if (rest < MIN_PIECE_MS || c.lengthMs - rest < MIN_PIECE_MS) return null
            val cut = c.inMs + rest
            return copy(clips = clips.take(i) + c.copy(outMs = cut) + c.copy(inMs = cut) + clips.drop(i + 1))
        }
        rest -= c.lengthMs
    }
    return null
}

/** Potongan yang bisa diputar berurutan: posisi ruler [start] memutar sumber [inMs]..[outMs]. */
data class PlaySegment(val start: Long, val inMs: Long, val outMs: Long, val source: String) {
    val end get() = start + (outMs - inMs)
}

/** Video utama lalu semua klip sambungan, dari berkas mana pun. */
fun EditState.playSegments(source: String, endMs: Long): List<PlaySegment> {
    val list = mutableListOf(PlaySegment(inMs, inMs, endMs, source))
    for (c in clips) list += PlaySegment(list.last().end, c.inMs, c.outMs, c.uri)
    return list
}
