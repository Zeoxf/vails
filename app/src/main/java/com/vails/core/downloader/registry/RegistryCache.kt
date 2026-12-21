package com.vails.core.downloader.registry

import com.vails.contract.SecurityUtils
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** Metadata cache registry. [sha256] mengikat isi berkas cache (cache rusak/diubah dianggap tidak ada). */
data class CacheMeta(
    val sourceUrl: String,
    val etag: String?,
    val lastModified: String?,
    val fetchedAt: Long,
    val sha256: String,
    /** Percobaan sinkron terakhir (berhasil atau gagal) — dasar jeda coba-ulang saat offline. */
    val lastAttemptAt: Long = 0L,
    val lastError: String? = null,
)

interface RegistryCacheStore {
    fun readMeta(): CacheMeta?

    /** Isi cache yang sudah dicocokkan dengan SHA-256 di meta; null bila tidak ada/rusak. */
    fun readBody(): ByteArray?

    fun write(body: ByteArray, meta: CacheMeta)

    /** Perbarui meta saja (304 Not Modified, atau catatan percobaan gagal) tanpa menyentuh isi. */
    fun writeMeta(meta: CacheMeta)

    fun clear()
}

class MemoryRegistryCache : RegistryCacheStore {
    private var meta: CacheMeta? = null
    private var body: ByteArray? = null
    @Synchronized override fun readMeta() = meta
    @Synchronized override fun readBody(): ByteArray? = body?.takeIf { meta?.sha256 == SecurityUtils.sha256Hex(it) }
    @Synchronized override fun write(body: ByteArray, meta: CacheMeta) { this.body = body; this.meta = meta }
    @Synchronized override fun writeMeta(meta: CacheMeta) { this.meta = meta }
    @Synchronized override fun clear() { meta = null; body = null }
}

/** Cache di folder privat aplikasi: `registry.json` (isi) + `registry.meta.json`. Tulis atomik (tmp → rename). */
class FileRegistryCache(private val dir: File) : RegistryCacheStore {
    private val bodyFile get() = File(dir, "registry.json")
    private val metaFile get() = File(dir, "registry.meta.json")

    @Synchronized
    override fun readMeta(): CacheMeta? = try {
        if (!metaFile.isFile) null else {
            val o = JSONObject(metaFile.readText())
            CacheMeta(
                sourceUrl = o.getString("sourceUrl"),
                etag = o.optString("etag", "").ifEmpty { null },
                lastModified = o.optString("lastModified", "").ifEmpty { null },
                fetchedAt = o.optLong("fetchedAt", 0L),
                sha256 = o.optString("sha256", ""),
                lastAttemptAt = o.optLong("lastAttemptAt", 0L),
                lastError = o.optString("lastError", "").ifEmpty { null },
            )
        }
    } catch (e: Exception) {
        null
    }

    @Synchronized
    override fun readBody(): ByteArray? {
        val meta = readMeta() ?: return null
        if (meta.sha256.isEmpty() || !bodyFile.isFile || bodyFile.length() > RegistryValidator.MAX_BYTES) return null
        val bytes = try { bodyFile.readBytes() } catch (e: IOException) { return null }
        return bytes.takeIf { SecurityUtils.sha256Hex(it) == meta.sha256 }
    }

    @Synchronized
    @Throws(IOException::class)
    override fun write(body: ByteArray, meta: CacheMeta) {
        dir.mkdirs()
        atomicWrite(bodyFile, body)
        writeMeta(meta)
    }

    @Synchronized
    override fun writeMeta(meta: CacheMeta) {
        dir.mkdirs()
        val o = JSONObject()
            .put("sourceUrl", meta.sourceUrl)
            .put("fetchedAt", meta.fetchedAt)
            .put("sha256", meta.sha256)
            .put("lastAttemptAt", meta.lastAttemptAt)
        meta.etag?.let { o.put("etag", it) }
        meta.lastModified?.let { o.put("lastModified", it) }
        meta.lastError?.let { o.put("lastError", it) }
        atomicWrite(metaFile, o.toString().toByteArray(Charsets.UTF_8))
    }

    @Synchronized
    override fun clear() {
        bodyFile.delete()
        metaFile.delete()
    }

    companion object {
        internal fun atomicWrite(target: File, bytes: ByteArray) {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, target.name + ".tmp")
            FileOutputStream(tmp).use { out ->
                out.write(bytes)
                out.flush()
                out.fd.sync()
            }
            if (!tmp.renameTo(target)) {
                target.delete()
                if (!tmp.renameTo(target)) throw IOException("Gagal menyimpan ${target.name}")
            }
        }
    }
}
