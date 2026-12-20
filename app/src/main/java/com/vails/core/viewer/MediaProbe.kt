package com.vails.core.viewer

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.vails.contract.AssetKind
import com.vails.contract.MediaAsset
import com.vails.core.library.Library
import java.security.MessageDigest

/** Info teknis untuk File Inspector. Semua field opsional. Panggil dari thread kerja. */
data class ProbeInfo(val width: Int = 0, val height: Int = 0, val bitrate: Long = 0L, val durationMs: Long = 0L, val title: String? = null, val artist: String? = null)

object MediaProbe {
    fun probe(context: Context, asset: MediaAsset): ProbeInfo {
        val uri = Uri.parse(asset.uri)
        return when (asset.kind) {
            AssetKind.PHOTO -> try {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
                ProbeInfo(width = o.outWidth.coerceAtLeast(0), height = o.outHeight.coerceAtLeast(0))
            } catch (e: Exception) { ProbeInfo() }
            else -> {
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(context, uri)
                    fun num(k: Int) = r.extractMetadata(k)?.toLongOrNull() ?: 0L
                    ProbeInfo(
                        width = num(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt(),
                        height = num(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt(),
                        bitrate = num(MediaMetadataRetriever.METADATA_KEY_BITRATE),
                        durationMs = num(MediaMetadataRetriever.METADATA_KEY_DURATION),
                        title = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE),
                        artist = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                    )
                } catch (e: Exception) {
                    ProbeInfo()
                } finally {
                    try { r.release() } catch (e: Exception) { }
                }
            }
        }
    }

    /** Sampul album tertanam (audio), atau null. */
    fun coverArt(context: Context, uri: Uri): Bitmap? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(context, uri)
            r.embeddedPicture?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        } catch (e: Exception) {
            null
        } finally {
            try { r.release() } catch (e: Exception) { }
        }
    }

    /** SHA-256 dari stream URI. null bila gagal. Thread kerja. */
    fun sha256(context: Context, uri: Uri, cancelled: () -> Boolean = { false }): String? {
        return try {
            val md = MessageDigest.getInstance("SHA-256")
            val ins = context.contentResolver.openInputStream(uri) ?: return null
            ins.use {
                val buf = ByteArray(64 * 1024)
                while (true) {
                    if (cancelled()) return null
                    val n = it.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            md.digest().joinToString("") { b -> "%02x".format(b) }
        } catch (e: Exception) {
            null
        }
    }
}

/** Membentuk [MediaAsset] sementara dari URI sembarang (mis. dari MediaStore) bila belum ada di indeks. */
object AssetFactory {
    fun fromUri(context: Context, uri: Uri): MediaAsset {
        val s = uri.toString()
        Library.index.all().firstOrNull { it.asset.uri == s }?.let { return it.asset }

        var name: String? = null
        var size = 0L
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    name = c.getString(0)
                    size = if (c.isNull(1)) 0L else c.getLong(1)
                }
            }
        } catch (e: Exception) {
            // abaikan: tetap pakai nilai bawaan
        }
        val mime = context.contentResolver.getType(uri) ?: guessMime(name)
        val kind = AssetKind.fromMime(mime) ?: AssetKind.VIDEO
        return MediaAsset(
            id = "uri-" + MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).take(6).joinToString("") { "%02x".format(it) },
            uri = s,
            mimeType = mime ?: "application/octet-stream",
            kind = kind,
            title = name ?: uri.lastPathSegment ?: "Media",
            sizeBytes = size,
            capturedAt = System.currentTimeMillis(),
        )
    }

    private fun guessMime(name: String?): String? = when (name?.substringAfterLast('.', "")?.lowercase()) {
        "mp4", "m4v", "3gp", "webm", "mkv" -> "video/*"
        "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic" -> "image/*"
        "mp3", "m4a", "aac", "ogg", "opus", "wav", "flac" -> "audio/*"
        else -> null
    }
}
