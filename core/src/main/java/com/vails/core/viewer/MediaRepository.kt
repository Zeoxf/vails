package com.vails.core.viewer

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore

enum class MediaKind(val label: String, val mediaType: Int) {
    IMAGE("Gambar", MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE),
    AUDIO("Audio", MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO),
    VIDEO("Video", MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO);

    companion object {
        fun fromMediaType(type: Int): MediaKind? = values().firstOrNull { it.mediaType == type }
    }
}

data class MediaItem(
    val id: Long,
    val name: String,
    val kind: MediaKind,
    val mime: String?,
    val sizeBytes: Long,
    val uri: Uri,
)

object MediaPermissions {
    fun required(): Array<String> =
        if (Build.VERSION.SDK_INT >= 33) {
            arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_AUDIO,
            )
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }

    /** Cukup salah satu izin diberikan; hasil query otomatis terbatas pada jenis yang diizinkan. */
    fun hasAccess(context: Context): Boolean =
        required().any { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
}

object MediaRepository {
    const val MAX_ITEMS = 500

    /** Daftar media lokal via MediaStore, terbaru dulu. [filter] null = semua jenis. */
    fun query(context: Context, filter: MediaKind?): List<MediaItem> {
        val kinds = filter?.let { listOf(it) } ?: MediaKind.values().toList()
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.SIZE,
        )
        // Nilai berasal dari enum (angka), bukan input pengguna.
        val selection = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (${kinds.joinToString(",") { it.mediaType.toString() }})"
        val result = ArrayList<MediaItem>()

        context.contentResolver.query(
            MediaStore.Files.getContentUri("external"),
            projection, selection, null,
            "${MediaStore.Files.FileColumns.DATE_ADDED} DESC",
        )?.use { c ->
            val iId = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
            val iName = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
            val iType = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
            val iMime = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
            val iSize = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
            while (c.moveToNext() && result.size < MAX_ITEMS) {
                val kind = MediaKind.fromMediaType(c.getInt(iType)) ?: continue
                val id = c.getLong(iId)
                result.add(
                    MediaItem(
                        id = id,
                        name = c.getString(iName) ?: "(tanpa nama)",
                        kind = kind,
                        mime = c.getString(iMime),
                        sizeBytes = c.getLong(iSize),
                        uri = ContentUris.withAppendedId(collectionFor(kind), id),
                    )
                )
            }
        }
        return result
    }

    private fun collectionFor(kind: MediaKind): Uri = when (kind) {
        MediaKind.IMAGE -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        MediaKind.AUDIO -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        MediaKind.VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    }

    fun formatSize(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024.0)
        bytes < 1024L * 1024 * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024))
        else -> "%.2f GB".format(bytes / (1024.0 * 1024 * 1024))
    }
}
