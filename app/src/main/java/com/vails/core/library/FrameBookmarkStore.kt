package com.vails.core.library

import com.vails.contract.SafeJsonFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * Bookmark/capture pada satu aset (bahan Contact Sheet/Filmstrip). [capturePath]/[thumbPath] null = bookmark waktu saja.
 * [captureAssetId] = id MediaAsset hasil capture di [JsonAssetIndex] (bila terdaftar).
 */
data class FrameBookmark(
    val id: String,
    val assetId: String,
    val positionMs: Long,
    val label: String = "",
    val capturePath: String? = null,
    val thumbPath: String? = null,
    val captureAssetId: String? = null,
    val createdAt: Long = 0L,
)

class JsonBookmarkStore(private val file: File) {

    @Synchronized
    fun forAsset(assetId: String): List<FrameBookmark> =
        read().filter { it.assetId == assetId }.sortedBy { it.positionMs }

    @Synchronized
    fun add(b: FrameBookmark) {
        val all = read().filter { it.id != b.id }.toMutableList()
        all += b
        write(all)
    }

    /** Hapus bookmark; berkas capture/thumb ikut dihapus bila [deleteFiles]. */
    @Synchronized
    fun remove(id: String, deleteFiles: Boolean = true): FrameBookmark? {
        val all = read().toMutableList()
        val hit = all.firstOrNull { it.id == id } ?: return null
        all.remove(hit)
        write(all)
        if (deleteFiles) {
            hit.thumbPath?.let { File(it).delete() }
            hit.capturePath?.let { File(it).delete() }
        }
        return hit
    }

    private var writable = true

    private fun read(): List<FrameBookmark> {
        val loaded = SafeJsonFile.load(file, { emptyList<FrameBookmark>() }, { writable = true; write(it) }) { text ->
            val arr = JSONObject(text).getJSONArray("bookmarks")
            val out = ArrayList<FrameBookmark>()
            var complete = true
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i)
                val id = o?.optString("id").orEmpty()
                val assetId = o?.optString("assetId").orEmpty()
                if (o == null || id.isBlank() || assetId.isBlank()) { complete = false; continue }
                out += FrameBookmark(
                    id = id,
                    assetId = assetId,
                    positionMs = o.optLong("positionMs", 0L),
                    label = o.optString("label", ""),
                    capturePath = o.optString("capturePath", "").takeIf { it.isNotBlank() },
                    thumbPath = o.optString("thumbPath", "").takeIf { it.isNotBlank() },
                    captureAssetId = o.optString("captureAssetId", "").takeIf { it.isNotBlank() },
                    createdAt = o.optLong("createdAt", 0L),
                )
            }
            SafeJsonFile.Parsed<List<FrameBookmark>>(out, complete)
        }
        writable = loaded.writable
        return loaded.value
    }

    private fun write(list: List<FrameBookmark>) {
        if (!writable) throw IOException("${file.name} tidak bisa dibaca/dikarantina; tidak ditimpa")
        val arr = JSONArray()
        list.forEach { b ->
            arr.put(JSONObject().apply {
                put("id", b.id); put("assetId", b.assetId); put("positionMs", b.positionMs); put("label", b.label)
                b.capturePath?.let { put("capturePath", it) }
                b.thumbPath?.let { put("thumbPath", it) }
                b.captureAssetId?.let { put("captureAssetId", it) }
                put("createdAt", b.createdAt)
            })
        }
        SafeJsonFile.writeAtomic(file, JSONObject().put("version", 1).put("bookmarks", arr).toString())
    }
}
