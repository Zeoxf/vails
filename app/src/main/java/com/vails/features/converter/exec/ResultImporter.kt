package com.vails.features.converter.exec

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import com.vails.contract.AssetKind
import com.vails.contract.ConverterHostRegistry
import com.vails.contract.ConverterRules
import com.vails.contract.MediaAsset
import com.vails.contract.SecurityUtils
import com.vails.contract.VailsFiles
import java.io.File
import java.util.UUID

/** Impor hasil dari worker/aplikasi eksternal ke Library: .part → hash → dedup → commit. */
object ResultImporter {
    /** Mengembalikan pesan untuk pengguna. Panggil dari thread kerja. */
    fun import(context: Context, uri: Uri, displayName: String): String {
        val host = ConverterHostRegistry.host ?: return "Ditolak: Library belum siap"
        val name = ConverterRules.sanitizeFileName(displayName, "impor")
        val mime = context.contentResolver.getType(uri)
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "")) ?: ""
        val kind = when (mime.substringBefore('/')) {
            "image" -> AssetKind.PHOTO; "audio" -> AssetKind.AUDIO; "video" -> AssetKind.VIDEO
            else -> return "Ditolak: hanya foto, audio, atau video"
        }
        val dir = File(VailsFiles.libraryDir(context), "converted").apply { mkdirs() }
        val id = UUID.randomUUID().toString()
        val part = File(dir, "$id.part")
        val out = File(dir, "${id.take(8)}-$name")
        return try {
            val src = context.contentResolver.openInputStream(uri) ?: return "Ditolak: berkas tidak bisa dibuka"
            src.use { i -> part.outputStream().use { i.copyTo(it) } }
            if (part.length() == 0L) return "Ditolak: berkas kosong"
            val hash = SecurityUtils.sha256Hex(part)
            val key = "import:$hash"
            if (host.findAssetByDedup(key) != null) return "Sudah ada di Library"
            if (!part.renameTo(out)) return "Ditolak: gagal menyimpan"
            try {
                host.commitAsset(MediaAsset(
                    id = id, uri = VailsFiles.uriFor(context, out).toString(), mimeType = mime, kind = kind,
                    title = out.nameWithoutExtension.substringAfter('-'), sha256 = hash, durationMs = 0L,
                    sizeBytes = out.length(), capturedAt = System.currentTimeMillis()), key)
            } catch (e: Exception) { out.delete(); throw e }
            "Diimpor ke Library"
        } catch (e: Exception) {
            "Ditolak: impor gagal"
        } finally { part.delete() }
    }
}
