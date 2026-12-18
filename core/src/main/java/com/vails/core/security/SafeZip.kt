package com.vails.core.security

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipFile

class ZipSlipException(entry: String) : SecurityException("Entri ZIP berbahaya (Zip Slip): $entry")

/** Ekstraksi ZIP yang aman dari Zip Slip dan zip bomb sederhana. */
object SafeZip {
    const val DEFAULT_MAX_ENTRIES = 10_000
    const val DEFAULT_MAX_TOTAL_BYTES = 512L * 1024 * 1024

    private val WINDOWS_DRIVE = Regex("^[A-Za-z]:")

    /**
     * Mengembalikan File tujuan [entryName] di dalam [root] (sudah canonical),
     * atau melempar [ZipSlipException] bila keluar dari [root].
     */
    fun resolveSafe(root: File, entryName: String): File {
        if (entryName.isEmpty() ||
            entryName.contains('\u0000') ||
            entryName.startsWith("/") ||
            entryName.startsWith("\\") ||
            WINDOWS_DRIVE.containsMatchIn(entryName)
        ) throw ZipSlipException(entryName)

        val canonicalRoot = root.canonicalFile
        val target = File(canonicalRoot, entryName.replace('\\', '/')).canonicalFile
        val inside = target.path == canonicalRoot.path ||
            target.path.startsWith(canonicalRoot.path + File.separator)
        if (!inside) throw ZipSlipException(entryName)
        return target
    }

    /**
     * Pass 1: validasi SEMUA entri. Pass 2: tulis berkas.
     * Jika ada satu entri berbahaya, tidak ada berkas yang ditulis.
     */
    fun extract(
        zip: File,
        destDir: File,
        maxEntries: Int = DEFAULT_MAX_ENTRIES,
        maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
    ) {
        destDir.mkdirs()
        val root = destDir.canonicalFile

        ZipFile(zip).use { zf ->
            var count = 0
            val validate = zf.entries()
            while (validate.hasMoreElements()) {
                val e = validate.nextElement()
                if (++count > maxEntries) throw IOException("Terlalu banyak entri ZIP (> $maxEntries)")
                resolveSafe(root, e.name)
            }

            var total = 0L
            val entries = zf.entries()
            while (entries.hasMoreElements()) {
                val e = entries.nextElement()
                val target = resolveSafe(root, e.name)
                if (e.isDirectory) {
                    target.mkdirs()
                    continue
                }
                target.parentFile?.mkdirs()
                zf.getInputStream(e).use { input ->
                    FileOutputStream(target).use { out ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > maxTotalBytes) throw IOException("Ukuran hasil ekstraksi melebihi batas")
                            out.write(buf, 0, n)
                        }
                    }
                }
            }
        }
    }
}
