package com.vails.core.album

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import android.widget.ImageView
import com.vails.contract.AssetKind
import com.vails.contract.MediaAsset
import java.util.concurrent.Executors

/** Pratinjau asinkron ber-cache. Tag ImageView mencegah gambar basi saat view didaur ulang. */
object Thumbs {
    private const val SIZE = 360
    private val pool = Executors.newFixedThreadPool(2)
    private val cache = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun bind(view: ImageView, a: MediaAsset) {
        val key = a.id + a.uri
        if (view.tag == key && view.drawable != null) return
        view.tag = key
        view.setImageBitmap(cache.get(key))
        if (cache.get(key) != null) return
        val app = view.context.applicationContext
        pool.execute {
            if (view.tag != key) return@execute
            val bmp = try { decode(app, a) } catch (e: Exception) { null } ?: return@execute
            cache.put(key, bmp)
            view.post { if (view.tag == key) view.setImageBitmap(bmp) }
        }
    }

    private fun decode(c: Context, a: MediaAsset): Bitmap? {
        val uri = Uri.parse(a.uri)
        if (a.kind == AssetKind.PHOTO) {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            c.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
            o.inSampleSize = (maxOf(o.outWidth, o.outHeight) / SIZE).coerceAtLeast(1)
            o.inJustDecodeBounds = false
            return c.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        }
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(c, uri)
            val full = if (a.kind == AssetKind.VIDEO) r.getFrameAtTime(1_000_000)
            else r.embeddedPicture?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
            full?.let {
                val s = SIZE.toFloat() / maxOf(it.width, it.height)
                if (s >= 1f) it else Bitmap.createScaledBitmap(it, (it.width * s).toInt().coerceAtLeast(1), (it.height * s).toInt().coerceAtLeast(1), true)
            }
        } finally {
            r.release()
        }
    }
}
