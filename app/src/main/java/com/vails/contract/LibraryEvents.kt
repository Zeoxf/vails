package com.vails.contract

/** Pemberitahuan isi Library berubah. Listener bisa dipanggil dari thread kerja. */
object LibraryEvents {
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
    fun add(l: () -> Unit) { listeners.add(l) }
    fun remove(l: () -> Unit) { listeners.remove(l) }
    fun changed() = listeners.forEach { it() }
}
