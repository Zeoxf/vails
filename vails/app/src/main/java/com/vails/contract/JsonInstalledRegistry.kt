package com.vails.contract

import org.json.JSONObject
import java.io.File

/** installed_packages.json: {"<id>": <versionCode>, ...} dengan tulis atomik. */
class JsonInstalledRegistry(private val file: File) : InstalledRegistry {

    @Synchronized
    override fun get(id: String): Long? {
        val obj = read()
        return if (obj.has(id)) obj.optLong(id, -1L).takeIf { it >= 0 } else null
    }

    @Synchronized
    override fun put(id: String, versionCode: Long) {
        val obj = read()
        obj.put(id, versionCode)
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(obj.toString())
        if (!tmp.renameTo(file)) {
            file.writeText(obj.toString())
            tmp.delete()
        }
    }

    /** Jumlah paket terpasang (untuk ringkasan Package Manager). */
    @Synchronized
    fun count(): Int = read().length()

    private fun read(): JSONObject = try {
        if (file.exists()) JSONObject(file.readText()) else JSONObject()
    } catch (e: Exception) {
        JSONObject()
    }
}
