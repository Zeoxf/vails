package com.vails.core.viewer

data class Marker(val timeMs: Long, val text: String)

/**
 * Parser penanda lirik/transkrip (Kotlin murni). Mendukung:
 *  - LRC: `[mm:ss.xx] teks` (boleh beberapa stempel waktu per baris), tag meta `[ar:...]` diabaikan
 *  - `mm:ss teks`, `h:mm:ss teks`, `mm:ss - teks`
 */
object TranscriptMarkers {
    private val BRACKET = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val PLAIN = Regex("""^\s*(?:(\d{1,2}):)?(\d{1,3}):(\d{2})(?:[.,](\d{1,3}))?\s*[-–—:]?\s*(.*)$""")

    private fun frac(s: String?): Long {
        if (s.isNullOrEmpty()) return 0L
        return (s.padEnd(3, '0').take(3)).toLong()
    }

    fun parse(text: String): List<Marker> {
        val out = ArrayList<Marker>()
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val stamps = ArrayList<Long>()
            var idx = 0
            var m = BRACKET.find(line, idx)
            // Hanya stempel yang berderet di awal baris yang dihitung.
            while (m != null && m.range.first == idx) {
                stamps += (m.groupValues[1].toLong() * 60 + m.groupValues[2].toLong()) * 1000 + frac(m.groupValues[3].ifEmpty { null })
                idx = m.range.last + 1
                m = BRACKET.find(line, idx)
            }
            if (stamps.isNotEmpty()) {
                val body = line.substring(idx).trim()
                stamps.forEach { out += Marker(it, body) }
                continue
            }
            val p = PLAIN.find(line) ?: continue
            val h = p.groupValues[1].ifEmpty { "0" }.toLong()
            val mm = p.groupValues[2].toLong()
            val ss = p.groupValues[3].toLong()
            if (ss >= 60) continue
            out += Marker(((h * 60 + mm) * 60 + ss) * 1000 + frac(p.groupValues[4].ifEmpty { null }), p.groupValues[5].trim())
        }
        return out.sortedBy { it.timeMs }
    }

    /** Indeks penanda aktif untuk [posMs] (terakhir yang waktunya <= posMs), -1 bila belum ada. */
    fun currentIndex(markers: List<Marker>, posMs: Long): Int {
        var lo = 0
        var hi = markers.size - 1
        var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (markers[mid].timeMs <= posMs) { ans = mid; lo = mid + 1 } else hi = mid - 1
        }
        return ans
    }
}
