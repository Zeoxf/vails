package com.vails.core.pm

import android.content.Context
import org.json.JSONObject
import java.io.File

/** installed_packages.json: id paket ZIP -> versionCode terpasang. */
class InstalledStore(context: Context) {
    private val file = File(context.filesDir, "installed_packages.json")

    @Synchronized
    fun get(id: String): Long? {
        val obj = read()
        return if (obj.has(id)) obj.getLong(id) else null
    }

    @Synchronized
    fun put(id: String, versionCode: Long) {
        val obj = read()
        obj.put(id, versionCode)
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(obj.toString())
        if (!tmp.renameTo(file)) {
            file.writeText(obj.toString())
            tmp.delete()
        }
    }

    private fun read(): JSONObject = try {
        if (file.exists()) JSONObject(file.readText()) else JSONObject()
    } catch (e: Exception) {
        JSONObject()
    }
}
