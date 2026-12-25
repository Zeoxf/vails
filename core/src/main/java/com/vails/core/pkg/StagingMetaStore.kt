package com.vails.core.pkg

import android.content.Context
import com.vails.contract.Failures
import com.vails.contract.SafeJsonFile
import com.vails.contract.SecurityUtils
import org.json.JSONObject
import java.io.File
import java.io.IOException

enum class HashStatus {
    VERIFIED, SELF_HASHED, MISMATCH;

    /** Teks untuk layar; [name] tetap dipakai untuk metadata tersimpan. */
    val label get() = name.replace('_', '-')

    companion object {
        fun of(actual: String, target: String?) = when {
            target.isNullOrBlank() -> SELF_HASHED
            target.trim().equals(actual, ignoreCase = true) -> VERIFIED
            else -> MISMATCH
        }
    }
}

/**
 * Cache persisten berkas staging. Hash hanya dipakai ulang bila path, ukuran, lastModified,
 * dan sourceUrl masih sama; [put] tanpa hash dipanggil saat berkas baru masuk staging.
 */
class StagingMetaStore(context: Context) {
    private val store = File(context.filesDir, "packages/.staging/StagingMetaStore.json")

    data class Meta(
        val sourceType: String,
        /** URL unduhan atau URI dokumen asal. */
        val sourceUrl: String,
        val name: String,
        /** Hash target dari manifest/pengguna; null = tidak ada. */
        val target: String? = null,
        val sha256: String? = null,
        /** JSON PackageSpec dari registry; null = tidak ada. */
        val spec: String? = null,
    )

    private var writable = true

    private fun all(): JSONObject {
        val loaded = SafeJsonFile.load(store, { JSONObject() }, {}) { SafeJsonFile.Parsed(JSONObject(it)) }
        writable = loaded.writable
        return loaded.value
    }

    private fun save(value: JSONObject) {
        if (!writable) return
        try {
            SafeJsonFile.writeAtomic(store, value.toString())
        } catch (e: IOException) {
            Failures.report("packages", "simpan staging", e) // cache: bisa dihitung ulang
        }
    }

    @Synchronized
    fun get(file: File): Meta? {
        val o = all().optJSONObject(file.absolutePath) ?: return null
        if (!file.isFile) return null
        val same = o.optLong("size") == file.length() && o.optLong("lastModified") == file.lastModified()
        fun text(key: String) = o.optString(key).takeIf { it.isNotEmpty() }
        return Meta(
            o.optString("sourceType", "Lokal"), o.optString("sourceUrl"), o.optString("name", file.name),
            text("target"), if (same) text("sha256") else null, text("spec"),
        )
    }

    @Synchronized
    fun put(file: File, m: Meta) {
        val o = JSONObject().put("size", file.length()).put("lastModified", file.lastModified())
            .put("sourceType", m.sourceType).put("sourceUrl", m.sourceUrl).put("name", m.name)
        m.target?.let { o.put("target", it) }
        m.sha256?.let { o.put("sha256", it) }
        m.spec?.let { o.put("spec", it) }
        save(all().put(file.absolutePath, o))
    }

    /** Hash dari cache, atau dihitung dari berkas yang sudah ada (tanpa impor ulang). */
    fun hash(file: File): String {
        val m = get(file) ?: Meta("Lokal", "", file.name)
        m.sha256?.let { return it }
        val computed = SecurityUtils.sha256Hex(file)
        put(file, m.copy(sha256 = computed))
        return computed
    }

    @Synchronized
    fun discard(file: File) {
        file.delete()
        save(all().apply { remove(file.absolutePath) })
    }
}
