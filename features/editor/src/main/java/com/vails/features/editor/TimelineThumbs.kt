package com.vails.features.editor

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** Frame kecil untuk track video. Diambil di latar belakang; gagal = batang warna biasa. */
object TimelineThumbs {
    private val cache = LruCache<String, Bitmap>(256)
    private val asked = ConcurrentHashMap.newKeySet<String>()
    private val worker = Executors.newSingleThreadExecutor()

    fun get(context: Context, uri: Uri, ms: Long, ready: () -> Unit): Bitmap? {
        val at = ms / 500 * 500
        val key = "$uri@$at"
        cache.get(key)?.let { return it }
        if (!asked.add(key)) return null
        val app = context.applicationContext
        worker.execute {
            val reader = MediaMetadataRetriever()
            val frame = runCatching {
                reader.setDataSource(app, uri)
                reader.getFrameAtTime(at * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let {
                    Bitmap.createScaledBitmap(it, (it.width * 96 / it.height).coerceAtLeast(1), 96, true)
                }
            }.getOrNull()
            runCatching { reader.release() }
            if (frame != null) {
                cache.put(key, frame)
                // Boleh diminta lagi bila kelak tergusur dari cache.
                asked.remove(key)
                ready()
            }
        }
        return null
    }
}
