package com.vails.core.downloader

/** Pecah tempelan multi-baris menjadi daftar tautan unik (Kotlin murni). Validasi tetap di QueueStore. */
object BatchUrls {
    const val MAX = 20

    fun parse(raw: String): List<String> = raw.split(Regex("\\s+"))
        .filter { it.contains("://") }
        .map { it.trimEnd('.', ',', ';', ')', ']') }
        .distinct()
}
