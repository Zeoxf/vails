package com.vails.core.downloader.ui

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import android.widget.ImageView
import android.widget.TextView
import java.util.concurrent.Executors

/** Thumbnail antrean (gambar, durasi, ukuran) dan pratinjau yang langsung diputar. */
object Preview {
    class Info(val bitmap: Bitmap?, val label: String, val isImage: Boolean)

    private val cache = object : LruCache<String, Info>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: String, value: Info) = value.bitmap?.allocationByteCount ?: 1024
    }
    private const val MAX_WIDTH = 720
    private val io = Executors.newSingleThreadExecutor()

    fun bind(activity: Activity, image: ImageView, text: TextView, source: String) {
        // Sudah tampil atau sedang dimuat untuk view ini: jangan antrekan ulang.
        if (image.tag == source) {
            cache.get(source)?.let { show(image, text, it) }
            return
        }
        image.tag = source
        cache.get(source)?.let { return show(image, text, it) }
        image.setImageDrawable(null)
        text.text = ""
        io.execute {
            val info = load(activity, Uri.parse(source))
            cache.put(source, info)
            activity.runOnUiThread { if (image.tag == source) show(image, text, info) }
        }
    }

    private fun show(image: ImageView, text: TextView, info: Info) {
        image.setImageBitmap(info.bitmap)
        text.text = info.label
    }

    private fun load(activity: Activity, uri: Uri): Info {
        val bytes = try {
            activity.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        } catch (e: Exception) {
            -1L
        }
        val size = if (bytes > 0) "%.1f MB".format(bytes / 1048576f) else ""
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        try {
            activity.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth > 0) {
                val small = BitmapFactory.Options().apply { inSampleSize = (bounds.outWidth / MAX_WIDTH).coerceAtLeast(1) }
                val bitmap = activity.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, small) }
                return Info(bitmap, size, true)
            }
        } catch (e: Exception) {
            // Bukan gambar; dicoba sebagai media.
        }
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(activity, uri)
            val sec = (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) / 1000
            val frame = r.frameAtTime?.let {
                val w = minOf(it.width, MAX_WIDTH)
                Bitmap.createScaledBitmap(it, w, (w.toLong() * it.height / it.width).toInt().coerceAtLeast(1), true)
            }
            Info(frame, listOf("%d:%02d".format(sec / 60, sec % 60), size).filter { it.isNotEmpty() }.joinToString(" · "), false)
        } catch (e: Exception) {
            Info(null, size, false)
        } finally {
            r.release()
        }
    }

    /** Info dari cache thumbnail, atau dimuat di latar belakang. */
    fun fetch(activity: Activity, source: String, done: (Info) -> Unit) {
        cache.get(source)?.let { return done(it) }
        io.execute {
            val info = load(activity, Uri.parse(source))
            cache.put(source, info)
            activity.runOnUiThread { done(info) }
        }
    }
}
