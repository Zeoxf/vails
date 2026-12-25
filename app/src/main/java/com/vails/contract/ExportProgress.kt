package com.vails.contract

/** Kemajuan render dari statistik FFmpeg. Ditulis Converter, dibaca Editor. */
object ExportProgress {
    @Volatile var millis = 0L
    @Volatile var frames = 0

    fun reset() { millis = 0; frames = 0 }

    /** Persen 0..99, atau -1 bila mesin belum melaporkan apa pun. Waktu 0 diganti hitungan frame. */
    fun percent(totalMs: Long, fps: Int): Int {
        val done = if (millis > 0) millis else frames * 1000L / fps.coerceAtLeast(1)
        return if (done <= 0 || totalMs <= 0) -1 else (done * 100 / totalMs).toInt().coerceIn(0, 99)
    }
}
