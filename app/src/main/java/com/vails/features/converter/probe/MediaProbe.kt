package com.vails.features.converter.probe

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.webkit.MimeTypeMap
import com.vails.contract.MediaGroup
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale

/** Hasil pemeriksaan satu masukan. Semua kolom aman dibaca walau probe sebagian gagal. */
data class ProbeResult(
    val uri: Uri,
    val mime: String,
    val ext: String,
    val group: MediaGroup,
    val sizeBytes: Long,
    val durationMs: Long = 0L,
    val videoCodec: String? = null,
    val audioCodec: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val sha256: String? = null,
    val nativeReadable: Boolean = false,
    val warnings: List<String> = emptyList(),
)

object MediaProbe {
    private val TEXT_EXT = setOf("md", "txt", "json", "csv")
    private val ARCHIVE_EXT = setOf("zip")

    fun groupOf(mime: String, ext: String): MediaGroup = when {
        mime.startsWith("image/") -> MediaGroup.PHOTO
        mime.startsWith("video/") -> MediaGroup.VIDEO
        mime.startsWith("audio/") -> MediaGroup.AUDIO
        mime == "application/zip" || ext in ARCHIVE_EXT -> MediaGroup.ARCHIVE
        mime.startsWith("text/") || mime == "application/json" || ext in TEXT_EXT -> MediaGroup.TEXT
        else -> MediaGroup.UNKNOWN
    }

    /**
     * Periksa [uri]. [withHash] = false untuk pratinjau cepat; hash penuh dihitung saat dibutuhkan (dedup).
     * Tidak melempar: kegagalan dicatat di [ProbeResult.warnings].
     */
    fun probe(context: Context, uri: Uri, displayName: String = "", withHash: Boolean = true): ProbeResult {
        val warnings = ArrayList<String>()
        val resolver = context.contentResolver
        val ext = (displayName.substringAfterLast('.', "").ifEmpty {
            MimeTypeMap.getFileExtensionFromUrl(uri.toString())
        }).lowercase(Locale.ROOT)
        val mime = (resolver.getType(uri)
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: "application/octet-stream").lowercase(Locale.ROOT)
        val group = groupOf(mime, ext)

        val size = try {
            resolver.openAssetFileDescriptor(uri, "r")?.use { it.length.coerceAtLeast(0L) } ?: 0L
        } catch (e: Exception) { warnings += "Ukuran tidak terbaca"; 0L }

        var duration = 0L; var vCodec: String? = null; var aCodec: String? = null
        var w = 0; var h = 0; var readable = false
        if (group == MediaGroup.VIDEO || group == MediaGroup.AUDIO) {
            try {
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(context, uri)
                    duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                    h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                } finally { r.release() }
            } catch (e: Exception) { warnings += "Metadata tidak terbaca" }
            try {
                val ex = MediaExtractor()
                try {
                    ex.setDataSource(context, uri, null)
                    for (i in 0 until ex.trackCount) {
                        val m = ex.getTrackFormat(i)
                        val type = m.getString(MediaFormat.KEY_MIME) ?: continue
                        if (type.startsWith("video/") && vCodec == null) vCodec = type
                        if (type.startsWith("audio/") && aCodec == null) aCodec = type
                    }
                    readable = ex.trackCount > 0
                } finally { ex.release() }
            } catch (e: Exception) { warnings += "Codec tidak terbaca" }
        } else readable = group != MediaGroup.UNKNOWN

        val hash = if (withHash) try {
            resolver.openInputStream(uri)?.use(::sha256Of)
        } catch (e: Exception) { warnings += "SHA-256 gagal"; null } else null

        return ProbeResult(uri, mime, ext, group, size, duration, vCodec, aCodec, w, h, hash, readable, warnings)
    }

    internal fun sha256Of(input: InputStream): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            md.update(buf, 0, n)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
