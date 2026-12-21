package com.vails.core.downloader.exec

import com.vails.contract.SecurityUtils
import com.vails.core.downloader.DownloadTarget
import java.io.File
import java.io.IOException

/**
 * Hasil commit. [uri] = URI konten untuk dibuka/dibagikan (FileProvider atau MediaStore), bisa null di JVM.
 * [file] terisi bila tersimpan sebagai berkas biasa (bukan MediaStore).
 */
data class CommitResult(
    val displayName: String,
    val mime: String,
    val uri: String?,
    val file: File?,
    val size: Long,
    val inMediaStore: Boolean = false,
)

/** Memindahkan .part yang sudah terverifikasi ke lokasi akhir. Implementasi Android: AndroidOutputCommitter. */
interface OutputCommitter {
    @Throws(IOException::class)
    fun commit(part: File, fileName: String, mime: String, target: DownloadTarget): CommitResult

    /** Varian yang tahu URL asal, untuk routing folder. Bawaan: abaikan URL. */
    @Throws(IOException::class)
    fun commit(part: File, fileName: String, mime: String, target: DownloadTarget, sourceUrl: String): CommitResult =
        commit(part, fileName, mime, target)
}

/**
 * Commit ke satu folder: nama unik dipesan dengan createNewFile (aman terhadap balapan), lalu rename atomik;
 * bila rename lintas-filesystem gagal, salin ke berkas sementara di folder tujuan lalu rename.
 */
class FileOutputCommitter(
    private val dir: () -> File,
    private val uriFor: (File) -> String? = { null },
) : OutputCommitter {

    override fun commit(part: File, fileName: String, mime: String, target: DownloadTarget): CommitResult {
        val root = dir()
        if (!(root.isDirectory || root.mkdirs())) throw IOException("Folder output tidak bisa dibuat: ${root.path}")
        val dest = reserveUnique(root, fileName)
        try {
            if (!part.renameTo(dest)) {
                val tmp = File(root, ".${dest.name}.${System.nanoTime()}.tmp")
                try {
                    part.inputStream().use { input -> tmp.outputStream().use { out -> input.copyTo(out, 64 * 1024) } }
                    if (!tmp.renameTo(dest)) throw IOException("Gagal memindahkan berkas ke folder output")
                } finally {
                    tmp.delete()
                }
                part.delete()
            }
        } catch (e: IOException) {
            dest.delete() // lepas pesanan nama
            throw e
        }
        return CommitResult(
            displayName = dest.name,
            mime = mime,
            uri = uriFor(dest),
            file = dest,
            size = dest.length(),
        )
    }

    private fun reserveUnique(root: File, wanted: String): File {
        val base = wanted.substringBeforeLast('.', wanted)
        val ext = if ('.' in wanted) "." + wanted.substringAfterLast('.') else ""
        for (i in 0..MAX_SUFFIX) {
            val name = if (i == 0) wanted else "$base ($i)$ext"
            val candidate = File(root, name)
            if (!SecurityUtils.isInside(root, candidate)) throw IOException("Nama berkas keluar dari folder output")
            if (candidate.createNewFile()) return candidate
        }
        throw IOException("Tidak bisa menentukan nama unik untuk $wanted")
    }

    private companion object {
        const val MAX_SUFFIX = 999
    }
}
