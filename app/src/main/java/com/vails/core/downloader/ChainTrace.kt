package com.vails.core.downloader

/** Ubah jejak "A ✓ → B ✗ [x ✗ → y ✓]" menjadi baris bertingkat yang mudah dibaca (Kotlin murni). */
object ChainTrace {
    fun format(log: String): String {
        val out = StringBuilder()
        val part = StringBuilder()
        var depth = 0
        fun flush() {
            val t = part.toString().trim()
            part.setLength(0)
            if (t.isNotEmpty()) out.append("    ".repeat(depth)).append(t).append('\n')
        }
        for (c in log) {
            when (c) {
                '→' -> flush()
                '[' -> { flush(); depth++ }
                ']' -> { flush(); if (depth > 0) depth-- }
                else -> part.append(c)
            }
        }
        flush()
        return out.toString().trimEnd()
    }
}
