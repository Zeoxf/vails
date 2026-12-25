package com.vails.core.downloader.engine

import com.vails.contract.SafeJsonFile
import com.vails.contract.SecurityUtils
import com.vails.core.downloader.DownloadDraft
import com.vails.core.downloader.DownloadEntry
import com.vails.core.downloader.DownloadStatus
import com.vails.core.downloader.DownloadTarget
import com.vails.core.downloader.UrlClassifier
import com.vails.core.downloader.UrlKind
import com.vails.core.downloader.UrlRules
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Antrean persisten dalam satu berkas JSON (tulis atomik: .tmp + fsync + rename).
 * Format kompatibel dengan downloads_queue.json versi 1.1.x (bidang baru opsional).
 */
class JsonQueueStore(
    private val file: File,
    private val clock: () -> Long = { System.currentTimeMillis() },
    /** Gagal menulis (mis. penyimpanan penuh) dilaporkan di sini; antrean tetap hidup di memori. */
    private val onSaveError: (IOException) -> Unit = {},
) : QueueStore {

    @Volatile
    override var degraded = false
        private set

    private val lock = Any()
    private var cache: MutableList<DownloadEntry>? = null
    private val listeners = CopyOnWriteArrayList<QueueStore.Listener>()

    override fun list(): List<DownloadEntry> = synchronized(lock) { items().toList() }

    override fun get(id: String): DownloadEntry? = synchronized(lock) { items().firstOrNull { it.id == id } }

    override fun add(draft: DownloadDraft): AddResult {
        // Tahap 1 (UrlClassifier): tempelan teks/shortlink dirapikan; tautan berkas langsung/GitHub dibiarkan apa adanya
        // (URL bertanda tangan tidak boleh diubah). Pembersihan pelacak hanya untuk tautan halaman media.
        val typed = draft.url.trim()
        val url = if (UrlRules.validate(typed) == null && UrlClassifier.classify(typed) is UrlKind.DirectOrGitHub) typed
        else UrlClassifier.clean(typed)
        UrlRules.validate(url)?.let { return AddResult.Invalid(it) }
        val sha = draft.sha256?.trim()?.takeIf { it.isNotEmpty() }
        if (sha != null && !SecurityUtils.isValidSha256(sha)) {
            return AddResult.Invalid("SHA-256 harus 64 karakter hex")
        }
        val result: AddResult
        val snapshot: List<DownloadEntry>
        synchronized(lock) {
            val items = items()
            if (!writable) return AddResult.Invalid("Antrean tidak bisa dibaca; berkas asli dibiarkan utuh")
            val key = UrlRules.normalize(url)
            items.firstOrNull { it.status.isLive && UrlRules.normalize(it.url) == key }
                ?.let { return AddResult.Duplicate(it) }
            if (items.size >= MAX_ENTRIES) {
                // Beri tempat dengan membuang entri terminal tertua.
                val oldest = items.filter { it.status.isTerminal }.minByOrNull { it.updatedAt }
                    ?: return AddResult.Full
                items.remove(oldest)
            }
            val now = clock()
            val entry = DownloadEntry(
                id = UUID.randomUUID().toString(),
                url = url,
                fileName = UrlRules.fileNameFor(url),
                sha256 = sha?.lowercase(),
                status = DownloadStatus.QUEUED,
                createdAt = now,
                target = draft.target,
                updatedAt = now,
            )
            items.add(entry)
            save(items)
            result = AddResult.Added(entry)
            snapshot = items.toList()
        }
        notifyListeners(snapshot)
        return result
    }

    override fun update(id: String, persist: Boolean, transform: (DownloadEntry) -> DownloadEntry): DownloadEntry? {
        val updated: DownloadEntry
        val snapshot: List<DownloadEntry>
        synchronized(lock) {
            val items = items()
            val i = items.indexOfFirst { it.id == id }
            if (i < 0) return null
            updated = transform(items[i]).copy(id = id)
            items[i] = updated
            if (persist) save(items)
            snapshot = items.toList()
        }
        notifyListeners(snapshot)
        return updated
    }

    override fun remove(id: String): DownloadEntry? {
        val removed: DownloadEntry
        val snapshot: List<DownloadEntry>
        synchronized(lock) {
            val items = items()
            removed = items.firstOrNull { it.id == id } ?: return null
            items.remove(removed)
            save(items)
            snapshot = items.toList()
        }
        notifyListeners(snapshot)
        return removed
    }

    override fun removeFinished(): List<DownloadEntry> {
        val removed: List<DownloadEntry>
        val snapshot: List<DownloadEntry>
        synchronized(lock) {
            val items = items()
            removed = items.filter { it.status.isTerminal }
            if (removed.isEmpty()) return emptyList()
            items.removeAll(removed.toSet())
            save(items)
            snapshot = items.toList()
        }
        notifyListeners(snapshot)
        return removed
    }

    override fun recoverInterrupted(pause: Boolean): Int {
        val count: Int
        val snapshot: List<DownloadEntry>
        synchronized(lock) {
            val items = items()
            var n = 0
            for (i in items.indices) {
                val e = items[i]
                if (e.status == DownloadStatus.RUNNING || e.status == DownloadStatus.RESOLVING || e.status == DownloadStatus.VERIFYING) {
                    // Setelah crash, item yang terputus dijeda agar tidak otomatis mengulang aksi yang sama.
                    val next = if (pause) DownloadStatus.PAUSED else DownloadStatus.QUEUED
                    items[i] = e.copy(status = next, nextRetryAt = 0L, updatedAt = clock())
                    n++
                }
            }
            if (n == 0) return 0
            save(items)
            count = n
            snapshot = items.toList()
        }
        notifyListeners(snapshot)
        return count
    }

    override fun addListener(listener: QueueStore.Listener): () -> Unit {
        listeners += listener
        return { listeners -= listener }
    }

    private fun notifyListeners(snapshot: List<DownloadEntry>) {
        for (l in listeners) {
            try {
                l.onChanged(snapshot)
            } catch (e: Exception) {
                // pendengar rusak tidak boleh mengganggu antrean
            }
        }
    }

    // ------------------------------------------------------------------ berkas

    private var writable = true

    private fun items(): MutableList<DownloadEntry> = cache ?: load().also { if (writable) cache = it }

    private fun load(): MutableList<DownloadEntry> {
        val existed = file.exists()
        val loaded = SafeJsonFile.load(file, { mutableListOf<DownloadEntry>().also { if (existed) degraded = true } }, { writable = true; save(it) }) { text ->
            val arr = JSONArray(text)
            val result = mutableListOf<DownloadEntry>()
            var complete = true
            for (i in 0 until arr.length()) {
                try {
                    result.add(parse(arr.getJSONObject(i)))
                } catch (e: Exception) {
                    complete = false
                }
            }
            if (!complete) degraded = true
            SafeJsonFile.Parsed(result, complete)
        }
        if (!loaded.writable) degraded = true
        writable = loaded.writable
        return loaded.value
    }

    private fun parse(o: JSONObject): DownloadEntry {
        val createdAt = o.optLong("createdAt", 0L)
        return DownloadEntry(
            id = o.getString("id"),
            url = o.getString("url"),
            fileName = o.optString("fileName", "download.bin"),
            sha256 = o.optString("sha256", "").ifEmpty { null },
            status = DownloadStatus.fromName(o.optString("status", "")),
            createdAt = createdAt,
            target = DownloadTarget.fromName(o.optString("target", "")),
            strategy = o.optString("strategy", "").ifEmpty { null },
            bytesDone = o.optLong("bytesDone", 0L),
            bytesTotal = o.optLong("bytesTotal", -1L),
            attempts = o.optInt("attempts", 0),
            nextRetryAt = o.optLong("nextRetryAt", 0L),
            error = o.optString("error", "").ifEmpty { null },
            outputName = o.optString("outputName", "").ifEmpty { null },
            outputUri = o.optString("outputUri", "").ifEmpty { null },
            externalId = o.optString("externalId", "").ifEmpty { null },
            provider = o.optString("provider", "").ifEmpty { null },
            log = o.optString("log", "").ifEmpty { null },
            resolvedUrl = o.optString("resolvedUrl", "").ifEmpty { null },
            title = o.optString("title", "").ifEmpty { null },
            caption = o.optString("caption", "").ifEmpty { null },
            author = o.optString("author", "").ifEmpty { null },
            updatedAt = o.optLong("updatedAt", createdAt),
        )
    }

    private fun toJson(e: DownloadEntry): JSONObject {
        val o = JSONObject()
            .put("id", e.id)
            .put("url", e.url)
            .put("fileName", e.fileName)
            .put("status", e.status.name)
            .put("createdAt", e.createdAt)
            .put("updatedAt", e.updatedAt)
            .put("target", e.target.name)
            .put("bytesDone", e.bytesDone)
            .put("bytesTotal", e.bytesTotal)
            .put("attempts", e.attempts)
            .put("nextRetryAt", e.nextRetryAt)
        e.sha256?.let { o.put("sha256", it) }
        e.strategy?.let { o.put("strategy", it) }
        e.error?.let { o.put("error", it) }
        e.outputName?.let { o.put("outputName", it) }
        e.outputUri?.let { o.put("outputUri", it) }
        e.externalId?.let { o.put("externalId", it) }
        e.provider?.let { o.put("provider", it) }
        e.log?.let { o.put("log", it) }
        e.resolvedUrl?.let { o.put("resolvedUrl", it) }
        e.title?.let { o.put("title", it) }
        e.caption?.let { o.put("caption", it) }
        e.author?.let { o.put("author", it) }
        return o
    }

    private fun save(items: List<DownloadEntry>) {
        try {
            if (!writable) throw IOException("${file.name} tidak bisa dibaca/dikarantina; tidak ditimpa")
            val arr = JSONArray()
            items.forEach { arr.put(toJson(it)) }
            SafeJsonFile.writeAtomic(file, arr.toString())
        } catch (e: IOException) {
            onSaveError(e)
        }
    }

    companion object {
        const val MAX_ENTRIES = 200
    }
}
