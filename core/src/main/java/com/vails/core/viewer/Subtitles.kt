package com.vails.core.viewer

/** Pembaca SRT/VTT sederhana: waktu mulai-selesai + teks tanpa tag. */
object Subtitles {
    data class Cue(val startMs: Long, val endMs: Long, val text: String)

    private val TIME = Regex("""(?:(\d{1,2}):)?(\d{1,2}):(\d{2})[.,](\d{1,3})\s*-->\s*(?:(\d{1,2}):)?(\d{1,2}):(\d{2})[.,](\d{1,3})""")
    private val TAG = Regex("""<[^>]*>|\{\\[^}]*\}""")

    fun parse(source: String): List<Cue> {
        val out = ArrayList<Cue>()
        val blocks = source.removePrefix("\uFEFF").replace("\r", "").split(Regex("\n\\s*\n"))
        for (block in blocks) {
            val lines = block.split("\n")
            val at = lines.indexOfFirst { TIME.containsMatchIn(it) }
            if (at < 0) continue
            val g = TIME.find(lines[at])?.groupValues ?: continue
            fun ms(i: Int): Long {
                val h = g[i].toLongOrNull() ?: 0L
                return ((h * 60 + g[i + 1].toLong()) * 60 + g[i + 2].toLong()) * 1000 + g[i + 3].padEnd(3, '0').toLong()
            }
            val text = lines.drop(at + 1).joinToString("\n") { TAG.replace(it, "").trim() }.trim()
            if (text.isNotEmpty()) out += Cue(ms(1), ms(5), text)
        }
        return out.sortedBy { it.startMs }
    }

    /** Teks pada [positionMs]; kosong bila tidak ada. Cue yang tumpang tindih digabung. */
    fun textAt(cues: List<Cue>, positionMs: Long): String =
        cues.filter { positionMs >= it.startMs && positionMs < it.endMs }.joinToString("\n") { it.text }
}
