package com.vails.features.converter.ui

/** Teks baris antrean; murni agar bisa diuji. */
object QueueText {
    fun formats(name: String, target: String) =
        "${name.substringAfterLast('.', "?").uppercase()} → ${target.uppercase()}"

    fun row(name: String, target: String, state: String, detail: String) =
        "$name\n${formats(name, target)} · $state" + if (detail.isEmpty()) "" else "\n$detail"
}
