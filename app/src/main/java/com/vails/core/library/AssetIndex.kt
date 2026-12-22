package com.vails.core.library

import com.vails.contract.AssetResolver
import com.vails.contract.MediaAsset
import com.vails.contract.MediaJson
import com.vails.contract.MediaUrlKey
import com.vails.contract.SafeJsonFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

enum class ChecksumStatus { UNKNOWN, VERIFIED, MISMATCH, NOT_APPLICABLE;
    companion object { fun fromName(n: String?) = values().firstOrNull { it.name == n } ?: UNKNOWN }
}

/** Sidecar metadata satu aset: [MediaAsset] + info pengayaan Downloader. */
data class AssetRecord(
    val asset: MediaAsset,
    val creator: String? = null,
    val checksumStatus: ChecksumStatus = ChecksumStatus.UNKNOWN,
    val noteCount: Int = 0,
    /** Kunci URL ternormalisasi ([MediaUrlKey]); dihitung saat disimpan. */
    val urlKey: String? = null,
)

enum class DuplicateReason { SAME_SHA256, SAME_URL, SAME_SIZE }

/** [strong] = layak ditawarkan "pakai ulang"; ukuran sama saja hanya petunjuk lemah. */
data class DuplicateMatch(val record: AssetRecord, val reasons: Set<DuplicateReason>) {
    val strong: Boolean get() = DuplicateReason.SAME_SHA256 in reasons || DuplicateReason.SAME_URL in reasons
}

/** Pilihan pengguna saat duplikat terdeteksi (UI di part 2/3). */
enum class DedupAction { REUSE_EXISTING, ATTACH_NOTE_TO_EXISTING, DOWNLOAD_ANYWAY }

/**
 * Indeks pustaka ringan (satu JSON, tulis atomik): sidecar metadata + deteksi duplikat.
 * Juga menjadi [AssetResolver] untuk ModuleRouter.
 */
class JsonAssetIndex(private val file: File) : AssetResolver {

    @Synchronized
    override fun resolve(assetId: String): MediaAsset? = read()[assetId]?.asset

    @Synchronized
    fun record(assetId: String): AssetRecord? = read()[assetId]

    @Synchronized
    fun all(): List<AssetRecord> = read().values.sortedByDescending { it.asset.capturedAt }

    @Synchronized
    fun put(r: AssetRecord) {
        val m = read()
        m[r.asset.id] = r.copy(urlKey = r.urlKey ?: MediaUrlKey.of(r.asset.sourceUrl))
        write(m)
    }

    @Synchronized
    fun remove(assetId: String): Boolean {
        val m = read()
        val had = m.remove(assetId) != null
        if (had) write(m)
        return had
    }

    @Synchronized
    fun setNoteCount(assetId: String, count: Int) {
        val m = read()
        val r = m[assetId] ?: return
        if (r.noteCount != count) {
            m[assetId] = r.copy(noteCount = count)
            write(m)
        }
    }

    /**
     * Cari duplikat. Panggil dua kali: (1) saat enqueue dengan [sourceUrl] saja, (2) setelah unduhan selesai
     * dengan [sha256]/[sizeBytes]. Urutan hasil: paling kuat dulu.
     */
    @Synchronized
    fun findDuplicates(sourceUrl: String?, sha256: String? = null, sizeBytes: Long = 0L, excludeId: String? = null): List<DuplicateMatch> {
        val key = MediaUrlKey.of(sourceUrl)
        val sha = sha256?.lowercase()?.takeIf { it.isNotBlank() }
        val out = ArrayList<DuplicateMatch>()
        for (r in read().values) {
            if (r.asset.id == excludeId) continue
            val reasons = LinkedHashSet<DuplicateReason>()
            if (sha != null && r.asset.sha256?.lowercase() == sha) reasons += DuplicateReason.SAME_SHA256
            if (key != null && (r.urlKey ?: MediaUrlKey.of(r.asset.sourceUrl)) == key) reasons += DuplicateReason.SAME_URL
            if (sizeBytes > 0 && r.asset.sizeBytes == sizeBytes) reasons += DuplicateReason.SAME_SIZE
            if (reasons.isNotEmpty()) out += DuplicateMatch(r, reasons)
        }
        return out.sortedWith(compareByDescending<DuplicateMatch> { it.strong }.thenByDescending { it.reasons.size })
    }

    /** false = berkas tidak bisa dibaca/dikarantina; [write] menolak menimpanya. */
    private var writable = true

    private fun read(): LinkedHashMap<String, AssetRecord> {
        val loaded = SafeJsonFile.load(file, { LinkedHashMap<String, AssetRecord>() }, { writable = true; write(it) }) { text ->
            val arr = JSONObject(text).getJSONArray("assets")
            val m = LinkedHashMap<String, AssetRecord>()
            var complete = true
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i)
                val asset = try { o?.optJSONObject("asset")?.let { MediaJson.assetFrom(it) } } catch (e: Exception) { null }
                if (o == null || asset == null) { complete = false; continue }
                m[asset.id] = AssetRecord(
                    asset = asset,
                    creator = o.optString("creator", "").takeIf { it.isNotBlank() },
                    checksumStatus = ChecksumStatus.fromName(o.optString("checksumStatus")),
                    noteCount = o.optInt("noteCount", 0),
                    urlKey = o.optString("urlKey", "").takeIf { it.isNotBlank() },
                )
            }
            SafeJsonFile.Parsed(m, complete)
        }
        writable = loaded.writable
        return loaded.value
    }

    private fun write(m: Map<String, AssetRecord>) {
        if (!writable) throw IOException("${file.name} tidak bisa dibaca/dikarantina; tidak ditimpa")
        val arr = JSONArray()
        m.values.forEach { r ->
            arr.put(JSONObject().apply {
                put("asset", MediaJson.toJson(r.asset))
                r.creator?.let { put("creator", it) }
                put("checksumStatus", r.checksumStatus.name)
                put("noteCount", r.noteCount)
                r.urlKey?.let { put("urlKey", it) }
            })
        }
        SafeJsonFile.writeAtomic(file, JSONObject().put("version", 1).put("assets", arr).toString())
    }
}
