package com.vails.features.converter.ui

/** Teks format antrean; murni agar bisa diuji. */
object QueueText {
    fun formats(name: String, target: String) =
        "${name.substringAfterLast('.', "?").uppercase()} → ${target.uppercase()}"
}
