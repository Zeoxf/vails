package com.vails.core.downloader.exec

import com.vails.contract.SecurityUtils
import java.io.File

/** Satu berkas sementara cacheDir/<id>.part (+ sidecar <id>.part.meta berisi validator ETag/Last-Modified). */
class PartFile(val file: File) {
    private val metaFile: File get() = File(file.path + ".meta")

    fun length(): Long = if (file.isFile) file.length() else 0L

    fun delete() {
        file.delete()
        metaFile.delete()
    }

    /** Validator server untuk If-Range supaya resume tidak menyambung ke berkas yang sudah berubah. */
    fun readValidator(): String? = try {
        if (metaFile.isFile) metaFile.readText().trim().takeIf { it.isNotEmpty() && it.length <= 256 } else null
    } catch (e: Exception) {
        null
    }

    fun writeValidator(value: String?) {
        try {
            if (value.isNullOrBlank()) metaFile.delete() else metaFile.writeText(value.trim())
        } catch (e: Exception) {
            // opsional: tanpa validator resume tetap diverifikasi lewat SHA-256 bila ada
        }
    }
}

/** Pemetaan id entri -> berkas .part di dalam [dir] (cacheDir). Path divalidasi (anti traversal). */
class PartStore(private val dir: File) {

    fun partFor(id: String): PartFile {
        require(ID.matches(id)) { "id unduhan tidak valid" }
        dir.mkdirs()
        return PartFile(SecurityUtils.safeResolve(dir, "$id.part"))
    }

    /** Hapus .part yatim (id tidak lagi aktif di antrean), mis. setelah crash atau entri dihapus. */
    fun purgeOrphans(liveIds: Set<String>): Int {
        var n = 0
        dir.listFiles()?.forEach { f ->
            val name = f.name
            val id = when {
                name.endsWith(".part") -> name.removeSuffix(".part")
                name.endsWith(".part.meta") -> name.removeSuffix(".part.meta")
                else -> return@forEach
            }
            if (f.isFile && id !in liveIds && f.delete()) n++
        }
        return n
    }

    private companion object {
        val ID = Regex("^[A-Za-z0-9_-]{8,64}$")
    }
}
