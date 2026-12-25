package com.vails.contract

/** Detik keluaran yang sudah dirender; -1 = belum ada laporan. Ditulis Converter, dibaca Editor. */
object ExportProgress {
    @Volatile var seconds = -1L
}
