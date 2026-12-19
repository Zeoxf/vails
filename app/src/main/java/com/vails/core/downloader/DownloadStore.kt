package com.vails.core.downloader

import com.vails.contract.SecurityUtils
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Antrean unduhan lokal (metadata + status) dalam satu berkas JSON. Belum mengunduh apa pun. */
class DownloadStore(
    private val file: File,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    sealed class AddResult {
        data class Added(val entry: DownloadEntry) : AddResult()
        data class Duplicate(val entry: DownloadEntry) : AddResult()
        data class Invalid(val reason: String) : AddResult()
        object Full : AddResult()
    }

    @Synchronized
    fun list(): List<DownloadEntry> = load()

    @Synchronized
    fun add(
        rawUrl: String,
        rawSha256: String? = null,
        rawFormat: String? = null,
        rawQuality: String? = null,
    ): AddResult {
        UrlRules.validate(rawUrl)?.let { return AddResult.Invalid(it) }
        val url = rawUrl.trim()
        val sha = rawSha256?.trim()?.takeIf { it.isNotEmpty() }
        if (sha != null && !SecurityUtils.isValidSha256(sha)) {
            return AddResult.Invalid("SHA-256 harus 64 karakter hex")
        }
        val format = DownloadOptions.sanitizeFormat(rawFormat)
        val items = load()
        items.firstOrNull { it.url == url && it.status == DownloadStatus.QUEUED }
            ?.let { return AddResult.Duplicate(it) }
        if (items.size >= MAX_ENTRIES) return AddResult.Full

        val entry = DownloadEntry(
            id = UUID.randomUUID().toString(),
            url = url,
            fileName = UrlRules.fileNameFor(url),
            sha256 = sha?.lowercase(),
            status = DownloadStatus.QUEUED,
            createdAt = clock(),
            format = format,
            quality = DownloadOptions.sanitizeQuality(format, rawQuality),
        )
        items.add(entry)
        save(items)
        return AddResult.Added(entry)
    }

    @Synchronized
    fun setStatus(id: String, status: DownloadStatus): Boolean {
        val items = load()
        val i = items.indexOfFirst { it.id == id }
        if (i < 0) return false
        items[i] = items[i].copy(status = status)
        save(items)
        return true
    }

    @Synchronized
    fun remove(id: String): Boolean {
        val items = load()
        val removed = items.removeAll { it.id == id }
        if (removed) save(items)
        return removed
    }

    private fun load(): MutableList<DownloadEntry> {
        if (!file.exists()) return mutableListOf()
        val result = mutableListOf<DownloadEntry>()
        try {
            val arr = JSONArray(file.readText())
            for (i in 0 until arr.length()) {
                try {
                    val o = arr.getJSONObject(i)
                    result.add(
                        DownloadEntry(
                            id = o.getString("id"),
                            url = o.getString("url"),
                            fileName = o.optString("fileName", "download.bin"),
                            sha256 = o.optString("sha256", "").ifEmpty { null },
                            status = DownloadStatus.fromName(o.optString("status", "")),
                            createdAt = o.optLong("createdAt", 0L),
                            format = o.optString("format", "").ifEmpty { null },
                            quality = o.optString("quality", "").ifEmpty { null },
                        )
                    )
                } catch (e: Exception) {
                    // lewati entri rusak
                }
            }
        } catch (e: Exception) {
            return mutableListOf() // berkas rusak -> mulai kosong
        }
        return result
    }

    private fun save(items: List<DownloadEntry>) {
        val arr = JSONArray()
        items.forEach { e ->
            val o = JSONObject()
                .put("id", e.id)
                .put("url", e.url)
                .put("fileName", e.fileName)
                .put("status", e.status.name)
                .put("createdAt", e.createdAt)
            e.sha256?.let { o.put("sha256", it) }
            e.format?.let { o.put("format", it) }
            e.quality?.let { o.put("quality", it) }
            arr.put(o)
        }
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(arr.toString())
        if (!tmp.renameTo(file)) {
            file.writeText(arr.toString())
            tmp.delete()
        }
    }

    companion object {
        const val MAX_ENTRIES = 200
    }
}
