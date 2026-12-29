package com.vails.core.library

import com.vails.contract.Failures
import com.vails.contract.SafeJsonFile
import org.json.JSONArray
import java.io.File
import java.io.IOException

/** Sampah lunak: hanya menandai id aset. Berkas & catatan tetap ada sampai dihapus permanen. */
class TrashStore(private val file: File) {
    private var cache: LinkedHashSet<String>? = null

    private var writable = true

    /** (id, true) saat masuk Sampah; (id, false) saat keluar. */
    var listener: ((String, Boolean) -> Unit)? = null

    private fun ids(): LinkedHashSet<String> {
        cache?.let { return it }
        // Berkas rusak dikarantina dulu; ID yang masih terbaca dipertahankan.
        val loaded = SafeJsonFile.load(file, { LinkedHashSet<String>() }, { writable = true; write(it) }) { text ->
            val arr = JSONArray(text)
            val set = LinkedHashSet<String>()
            var complete = true
            for (i in 0 until arr.length()) {
                val id = arr.opt(i) as? String
                if (id.isNullOrBlank()) complete = false else set.add(id)
            }
            SafeJsonFile.Parsed(set, complete)
        }
        writable = loaded.writable
        return loaded.value.also { if (writable) cache = it }
    }

    @Synchronized
    fun contains(id: String): Boolean = id in ids()

    @Synchronized
    fun all(): List<String> = ids().toList()

    @Synchronized
    fun add(id: String) {
        if (ids().add(id)) {
            save()
            listener?.invoke(id, true)
        }
    }

    @Synchronized
    fun restore(id: String) {
        if (ids().remove(id)) {
            save()
            listener?.invoke(id, false)
        }
    }

    private fun write(set: Set<String>) = SafeJsonFile.writeAtomic(file, JSONArray(set.toList()).toString())

    private fun save() {
        if (!writable) return
        try {
            write(ids())
        } catch (e: IOException) {
            Failures.report("library", "simpan sampah", e) // tetap berlaku di memori
        }
    }
}
