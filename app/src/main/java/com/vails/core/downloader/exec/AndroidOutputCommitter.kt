package com.vails.core.downloader.exec

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import com.vails.contract.VailsFiles
import com.vails.core.downloader.DownloadMime
import com.vails.core.downloader.DownloadTarget
import java.io.File
import java.io.IOException

/**
 * Commit untuk Android:
 *  - Android 10+ dan MIME gambar/video/audio -> MediaStore (Pictures|Movies|Music/Vails), tanpa salinan ganda.
 *  - Selain itu (atau MediaStore gagal) -> folder Download aplikasi ([VailsFiles.downloadsDir]) + URI FileProvider.
 */
class AndroidOutputCommitter(private val context: Context) : OutputCommitter {

    private val files = FileOutputCommitter(
        dir = { VailsFiles.downloadsDir(context) },
        uriFor = { f -> VailsFiles.uriFor(context, f).toString() },
    )

    override fun commit(part: File, fileName: String, mime: String, target: DownloadTarget): CommitResult {
        val kind = DownloadMime.kindOf(mime)
        if (kind != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                return toMediaStore(part, fileName, mime, kind)
            } catch (e: Exception) {
                // izin/penyimpanan MediaStore bermasalah -> cadangan ke folder aplikasi
            }
        }
        return files.commit(part, fileName, mime, target)
    }

    private fun toMediaStore(part: File, name: String, mime: String, kind: DownloadMime.Kind): CommitResult {
        val volume = MediaStore.VOLUME_EXTERNAL_PRIMARY
        val (collection, relativeDir) = when (kind) {
            DownloadMime.Kind.IMAGE -> MediaStore.Images.Media.getContentUri(volume) to "Pictures/Vails"
            DownloadMime.Kind.VIDEO -> MediaStore.Video.Media.getContentUri(volume) to "Movies/Vails"
            DownloadMime.Kind.AUDIO -> MediaStore.Audio.Media.getContentUri(volume) to "Music/Vails"
        }
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: throw IOException("MediaStore menolak penyisipan")
        try {
            val size = part.length()
            resolver.openOutputStream(uri, "w")?.use { out ->
                part.inputStream().use { it.copyTo(out, 64 * 1024) }
            } ?: throw IOException("MediaStore tidak membuka aliran tulis")
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            val shown = resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            } ?: name
            part.delete()
            return CommitResult(displayName = shown, mime = mime, uri = uri.toString(), file = null, size = size, inMediaStore = true)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }
}
