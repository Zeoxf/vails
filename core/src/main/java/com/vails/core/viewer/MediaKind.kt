package com.vails.core.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.webkit.MimeTypeMap

enum class MediaKind {
    IMAGE, AUDIO, VIDEO, UNKNOWN;

    companion object {
        fun detect(context: Context, uri: Uri): MediaKind {
            val mime = context.contentResolver.getType(uri)
                ?: MimeTypeMap.getFileExtensionFromUrl(uri.toString())
                    ?.let { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it.lowercase()) }
                ?: return UNKNOWN
            return when {
                mime.startsWith("image/") -> IMAGE
                mime.startsWith("audio/") -> AUDIO
                mime.startsWith("video/") -> VIDEO
                else -> UNKNOWN
            }
        }
    }
}

object BitmapLoader {
    /** Decode dengan sampling agar foto besar tidak menyebabkan OOM. */
    fun decode(context: Context, uri: Uri, maxPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxPx && bounds.outHeight / (sample * 2) >= maxPx) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    }
}
