package com.vails.core.library

import android.content.Context
import android.net.Uri
import com.vails.contract.AssetKind
import com.vails.contract.MediaAsset
import com.vails.core.diag.DiagLog
import com.vails.core.downloader.DownloadEntry
import com.vails.core.downloader.DownloadMime
import com.vails.core.downloader.DownloadStatus
import java.security.MessageDigest

/**
 * Jembatan Downloader -> Pustaka (1.1.8 part 3). Dipanggil di thread pekerja saat unduhan selesai:
 *  1. buat sidecar [AssetRecord] (judul, provider, SHA-256, status checksum, sumber),
 *  2. tautkan otomatis catatan draft (Draft Queue Link),
 *  3. catat bila SHA-256 sama dengan aset lama (dedup pasca-unduh).
 * Arsip/plugin (bukan video/foto/audio) tidak dimasukkan ke pustaka media.
 */
object LibraryBridge {

    fun onDownloadDone(context: Context, e: DownloadEntry): AssetRecord? {
        if (e.status != DownloadStatus.DONE) return null
        val uri = e.outputUri ?: return null
        val name = e.outputName ?: e.fileName
        val mime = DownloadMime.resolve(null, name)
        val kind = AssetKind.fromMime(mime) ?: return null

        val userSha = e.sha256?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val sha = userSha ?: sha256Of(context, uri)
        val now = System.currentTimeMillis()
        val asset = MediaAsset(
            id = "dl-" + e.id,
            uri = uri,
            mimeType = mime,
            kind = kind,
            title = e.title?.takeIf { it.isNotBlank() } ?: name.substringBeforeLast('.', name),
            caption = e.caption.orEmpty(),
            sourceUrl = e.url,
            providerUsed = e.provider,
            sha256 = sha,
            durationMs = if (kind == AssetKind.PHOTO) 0L else durationOf(context, uri),
            sizeBytes = e.bytesTotal.coerceAtLeast(0L),
            capturedAt = now,
        )
        val dups = Library.index.findDuplicates(e.url, sha, asset.sizeBytes, excludeId = asset.id).filter { it.strong }
        val status = when {
            userSha != null -> ChecksumStatus.VERIFIED // sudah dicocokkan Finalizer
            sha != null -> ChecksumStatus.UNKNOWN // dihitung lokal, tidak ada pembanding
            else -> ChecksumStatus.UNKNOWN
        }
        val record = AssetRecord(asset = asset, creator = e.author?.takeIf { it.isNotBlank() } ?: creatorFromUrl(e.url), checksumStatus = status)
        Library.index.put(record)
        val linked = Library.notes.linkDraftsToAsset(asset, now)
        Library.refreshNoteCount(asset.id)
        DiagLog.add("lib", "asset ${asset.id} kind=${kind.name} draftNotesLinked=$linked duplicates=${dups.size}")
        return Library.index.record(asset.id)
    }

    private fun sha256Of(context: Context, uri: String): String? = try {
        context.contentResolver.openInputStream(Uri.parse(uri))?.use { ins ->
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = ins.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
            md.digest().joinToString("") { b -> "%02x".format(b) }
        }
    } catch (ex: Exception) {
        null
    }

    private val CREATOR_REGEX = Regex("""/@([A-Za-z0-9_.]{2,30})(?:/|$|\?)""")

    /** Heuristik: URL gaya TikTok/YouTube memuat `/@handle/`. null bila tidak ada. */
    fun creatorFromUrl(url: String?): String? =
        url?.let { CREATOR_REGEX.find(it)?.groupValues?.get(1)?.let { h -> "@$h" } }

    private fun durationOf(context: Context, uri: String): Long {
        val r = android.media.MediaMetadataRetriever()
        return try {
            r.setDataSource(context, Uri.parse(uri))
            r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (ex: Exception) {
            0L
        } finally {
            try { r.release() } catch (ex: Exception) { }
        }
    }
}
