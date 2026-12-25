package com.vails.contract

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * INDEX_PENDING: media sudah tersimpan tetapi belum masuk AssetIndex. Penanda
 * "<berkas>.pending.json" disimpan di samping media dan dicoba lagi saat Album dimuat / konversi berikutnya.
 */
object PendingIndex {
    private const val SUFFIX = ".pending.json"

    fun write(media: File, asset: MediaAsset, dedupKey: String) {
        File(media.path + SUFFIX).writeText(
            JSONObject().put("asset", MediaJson.toJson(asset)).put("dedupKey", dedupKey).toString(),
        )
    }

    @Synchronized
    fun retry(context: Context) {
        val host = ConverterHostRegistry.host ?: return
        VailsFiles.convertedDir(context).listFiles { f -> f.name.endsWith(SUFFIX) }?.forEach { marker ->
            try {
                val media = File(marker.path.removeSuffix(SUFFIX))
                if (!media.isFile) { marker.delete(); return@forEach }
                val o = JSONObject(marker.readText())
                // URI dibuat ulang: kegagalan awal bisa jadi justru di tahap URI.
                val json = o.getJSONObject("asset").put("uri", VailsFiles.uriFor(context, media).toString())
                val asset = MediaJson.assetFrom(json) ?: return@forEach
                host.commitAsset(asset, o.getString("dedupKey"))
                marker.delete()
            } catch (e: Exception) {
                // Penanda dipertahankan untuk percobaan berikutnya.
            }
        }
    }
}
