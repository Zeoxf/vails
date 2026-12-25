package com.vails.core.downloader.exec

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import com.vails.contract.VailsFiles
import com.vails.core.downloader.DownloadMime
import com.vails.core.downloader.DownloadTarget
import com.vails.core.downloader.NameTemplate
import com.vails.core.downloader.QueuePrefs
import java.io.File
import java.io.IOException

/**
 * Commit untuk Android:
 *  - Android 10+ dan MIME gambar/video/audio -> MediaStore (Pictures|Movies|Music/Vails), tanpa salinan ganda.
 *  - Selain itu (atau MediaStore gagal) -> folder Download aplikasi ([VailsFiles.downloadsDir]) + URI FileProvider.
 */
class AndroidOutputCommitter(private val context: Context) : OutputCommitter {

    private val ARCHIVES = setOf("zip", "rar", "7z", "tar", "gz")

    private val files = FileOutputCommitter(
        dir = { VailsFiles.downloadsDir(context) },
        uriFor = { f -> VailsFiles.uriFor(context, f).toString() },
    )

    override fun commit(part: File, fileName: String, mime: String, target: DownloadTarget): CommitResult =
        commit(part, fileName, mime, target, "")

    override fun commit(part: File, fileName: String, mime: String, target: DownloadTarget, sourceUrl: String): CommitResult {
        val queue = QueuePrefs(context)
        val platform = QueuePrefs.platformOf(sourceUrl)
        val folder = if (queue.platformFolders) platform else ""
        // Hanya media yang diberi template; arsip/paket memakai nama aslinya.
        val finalName = if (DownloadMime.kindOf(mime) != null) NameTemplate.apply(queue.nameTemplate, fileName, platform) else fileName
        val kind = DownloadMime.kindOf(mime)
        if (kind != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                return toMediaStore(part, finalName, mime, kind, folder)
            } catch (e: Exception) {
                // izin/penyimpanan MediaStore bermasalah -> cadangan ke folder aplikasi
            }
        }
        // Non-media dipisah per tipe bila routing folder aktif.
        if (kind == null && queue.platformFolders) {
            val type = if (finalName.substringAfterLast('.', "").lowercase() in ARCHIVES) "Arsip" else "Lainnya"
            return FileOutputCommitter(
                dir = { java.io.File(VailsFiles.downloadsDir(context), type) },
                uriFor = { f -> VailsFiles.uriFor(context, f).toString() },
            ).commit(part, finalName, mime, target)
        }
        return files.commit(part, finalName, mime, target)
    }

    private fun toMediaStore(part: File, name: String, mime: String, kind: DownloadMime.Kind, folder: String): CommitResult {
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
            put(MediaStore.MediaColumns.RELATIVE_PATH, if (folder.isEmpty()) relativeDir else "$relativeDir/$folder")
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
