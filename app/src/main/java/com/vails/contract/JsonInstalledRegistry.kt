package com.vails.contract

import org.json.JSONObject
import java.io.File
import java.io.IOException

/** installed_packages.json: {"<id>": <versionCode>} dengan tulis atomik dan migrasi format/ID lama. */
class JsonInstalledRegistry(private val file: File) : InstalledRegistry {

    override fun get(id: String): Long? = synchronized(LOCK) { versionOf(read().opt(EngineStore.canonical(id))) }

    override fun put(id: String, versionCode: Long) = synchronized(LOCK) {
        write(file, read().put(EngineStore.canonical(id), versionCode))
    }

    fun remove(id: String) = synchronized(LOCK) {
        val obj = read()
        if (obj.remove(EngineStore.canonical(id)) != null) write(file, obj)
    }

    /** Metadata tambahan per paket, di berkas pendamping agar count() tetap benar. */
    fun putMeta(id: String, meta: JSONObject?) = synchronized(LOCK) {
        val side = File(file.parentFile, "installed_meta.json")
        val loaded = SafeJsonFile.load(side, { JSONObject() }, {}) { SafeJsonFile.Parsed(JSONObject(it)) }
        if (!loaded.writable) throw IOException("${side.name} tidak bisa dibaca; tidak ditimpa")
        val all = loaded.value
        EngineStore.LEGACY_IDS.forEach { all.remove(it) }
        val key = EngineStore.canonical(id)
        if (meta == null) all.remove(key) else all.put(key, meta)
        write(side, all)
    }

    /** Jumlah paket terpasang (untuk ringkasan Package Manager). */
    fun count(): Int = synchronized(LOCK) { read().length() }

    private fun versionOf(v: Any?): Long? = when (v) {
        is Number -> v.toLong()
        is String -> v.toLongOrNull()
        is JSONObject -> versionOf(v.opt("versionCode"))
        else -> null
    }?.takeIf { it >= 0 }

    /** Berkas rusak dikarantina (nama unik); entri yang selamat dipertahankan. */
    private fun read(): JSONObject {
        var changed = false
        var dropped = false
        val loaded = SafeJsonFile.load(file, { JSONObject() }, { writable = true; write(file, it) }) { text ->
            val raw = JSONObject(text)
            val clean = JSONObject()
            raw.keys().asSequence().toList().forEach { key ->
                val value = raw.opt(key)
                val version = versionOf(value)
                val id = EngineStore.canonical(key)
                if (id != key || value !is Number) changed = true
                if (version != null) clean.put(id, maxOf(version, versionOf(clean.opt(id)) ?: 0L)) else dropped = true
            }
            SafeJsonFile.Parsed(clean, !dropped)
        }
        writable = loaded.writable
        if (writable && changed && !dropped) {
            try { write(file, loaded.value) } catch (e: IOException) { Failures.report("packages", "migrasi registry", e) }
        }
        return loaded.value
    }

    private var writable = true

    private fun write(target: File, obj: JSONObject) {
        if (target == file && !writable) throw IOException("${target.name} tidak bisa dibaca; tidak ditimpa")
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeText(obj.toString())
        if (!tmp.renameTo(target)) { tmp.delete(); throw IOException("Gagal menyimpan ${target.name}") }
    }

    private companion object {
        /** Kunci bersama: registry dibuat di beberapa tempat dan thread. */
        val LOCK = Any()
    }
}
