package com.vails.core.library

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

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

    private fun read(): List<FrameBookmark> {
        val out = ArrayList<FrameBookmark>()
        try {
            if (file.exists()) {
                val arr = JSONObject(file.readText()).optJSONArray("bookmarks") ?: return out
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id")
                    val assetId = o.optString("assetId")
                    if (id.isBlank() || assetId.isBlank()) continue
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
            }
        } catch (e: Exception) {
            // rusak: mulai kosong
        }
        return out
    }

    private fun write(list: List<FrameBookmark>) {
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
        val root = JSONObject().put("version", 1).put("bookmarks", arr)
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(root.toString())
        if (!tmp.renameTo(file)) {
            file.writeText(root.toString())
            tmp.delete()
        }
    }
}
