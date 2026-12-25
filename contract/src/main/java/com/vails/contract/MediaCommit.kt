package com.vails.contract

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

/** Kode tahap commit yang tampil di Salin Log. */
enum class CommitCode { STAGE_MISSING, MKDIR_FAIL, COPY_IO, VERIFY_SIZE, VERIFY_HASH, INDEX_ERR }

class CommitException(val code: CommitCode, detail: String) : IOException("${code.name}: $detail")

/**
 * Commit media: rename bila satu mount, jika gagal salin streaming + fsync + verifikasi ukuran/hash.
 * Kotlin murni. Tidak pernah menimpa berkas lain: nama bentrok diberi akhiran -1, -2, dst.
 */
object MediaCommit {

    fun commit(
        stage: File,
        dir: File,
        name: String,
        sha256: String,
        rename: (File, File) -> Boolean = { a, b -> a.renameTo(b) },
    ): File {
        val size = stage.length()
        if (!stage.isFile || size <= 0L) throw CommitException(CommitCode.STAGE_MISSING, "hasil sementara tidak ada atau kosong")
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) throw CommitException(CommitCode.MKDIR_FAIL, dir.name)
        val dest = reserve(dir, name)
        var done = false
        var copy: File? = null
        try {
            if (!rename(stage, dest)) {
                val tmp = File(dir, dest.name + ".commit.part").also { copy = it }
                try {
                    FileInputStream(stage).use { input ->
                        FileOutputStream(tmp).use { out ->
                            input.copyTo(out, 64 * 1024)
                            out.fd.sync()
                        }
                    }
                } catch (e: IOException) {
                    throw CommitException(CommitCode.COPY_IO, e.javaClass.simpleName)
                }
                if (tmp.length() != size) throw CommitException(CommitCode.VERIFY_SIZE, "${tmp.length()} != $size")
                if (SecurityUtils.sha256Hex(tmp) != sha256) throw CommitException(CommitCode.VERIFY_HASH, "salinan berbeda")
                if (!tmp.renameTo(dest)) throw CommitException(CommitCode.COPY_IO, "rename salinan ditolak")
                stage.delete()
            }
            if (dest.length() != size) throw CommitException(CommitCode.VERIFY_SIZE, "${dest.length()} != $size")
            done = true
            return dest
        } finally {
            copy?.delete()
            // Hanya cadangan nama/hasil gagal milik kita yang dihapus.
            if (!done) dest.delete()
        }
    }

    /** Memesan nama secara atomik (createNewFile) agar dua pekerjaan tidak memakai nama yang sama. */
    private fun reserve(dir: File, name: String): File {
        val stem = name.substringBeforeLast('.')
        val ext = name.substringAfterLast('.', "")
        var n = 0
        while (n < 1000) {
            val candidate = when {
                n == 0 -> name
                ext.isEmpty() -> "$stem-$n"
                else -> "$stem-$n.$ext"
            }
            val f = File(dir, candidate)
            try {
                if (f.createNewFile()) return f
            } catch (e: IOException) {
                throw CommitException(CommitCode.COPY_IO, "tidak bisa membuat berkas tujuan")
            }
            n++
        }
        throw CommitException(CommitCode.COPY_IO, "terlalu banyak nama bentrok")
    }
}
