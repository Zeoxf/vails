package com.vails.core.library

import org.json.JSONArray
import java.io.File

/** Sampah lunak: hanya menandai id aset. Berkas & catatan tetap ada sampai dihapus permanen. */
class TrashStore(private val file: File) {
    private var cache: LinkedHashSet<String>? = null

    private fun ids(): LinkedHashSet<String> = cache ?: LinkedHashSet<String>().also { set ->
        try {
            if (file.exists()) {
                val arr = JSONArray(file.readText())
                for (i in 0 until arr.length()) set.add(arr.getString(i))
            }
        } catch (e: Exception) {
            // Berkas rusak: anggap sampah kosong; tidak ada media yang hilang.
        }
        cache = set
    }

    @Synchronized
    fun contains(id: String): Boolean = id in ids()

    @Synchronized
    fun all(): List<String> = ids().toList()

    @Synchronized
    fun add(id: String) {
        if (ids().add(id)) save()
    }

    @Synchronized
    fun restore(id: String) {
        if (ids().remove(id)) save()
    }

    private fun save() {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(JSONArray(ids().toList()).toString())
        if (!tmp.renameTo(file)) {
            file.writeText(tmp.readText())
            tmp.delete()
        }
    }
}
