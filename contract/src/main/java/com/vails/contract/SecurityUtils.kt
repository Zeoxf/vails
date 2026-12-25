package com.vails.contract

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipFile

class ChecksumMismatchException(message: String) : Exception(message)

class ZipSlipException(entry: String) : SecurityException("Entri ZIP berbahaya (Zip Slip): $entry")

/** Helper keamanan: verifikasi SHA-256 dan ekstraksi ZIP yang aman dari Zip Slip. */
object SecurityUtils {
    const val MAX_ZIP_ENTRIES = 10_000
    const val MAX_ZIP_TOTAL_BYTES = 512L * 1024 * 1024

    private val HEX64 = Regex("^[0-9a-fA-F]{64}$")
    private val WINDOWS_DRIVE = Regex("^[A-Za-z]:")

    // ---------- SHA-256 ----------

    fun isValidSha256(value: String): Boolean = HEX64.matches(value.trim())

    fun sha256Hex(bytes: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(bytes))

    fun sha256Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return hex(md.digest())
    }

    /** true hanya jika [expected] 64 hex valid dan cocok dengan hash [file]. */
    fun verifySha256(file: File, expected: String): Boolean {
        val exp = expected.trim()
        if (!isValidSha256(exp)) return false
        return MessageDigest.isEqual(sha256Hex(file).toByteArray(), exp.lowercase().toByteArray())
    }

    // ---------- Path policy ----------

    /** true jika [file] (canonical, setelah resolusi symlink/..) berada di dalam [root]. */
    fun isInside(root: File, file: File): Boolean {
        val r = root.canonicalFile
        val f = file.canonicalFile
        return f.path == r.path || f.path.startsWith(r.path + File.separator)
    }

    fun isInsideAny(roots: List<File>, file: File): Boolean = roots.any { isInside(it, file) }

    // ---------- Zip Slip ----------

    /** File tujuan [entryName] di dalam [root], atau lempar [ZipSlipException] bila keluar dari root. */
    fun safeResolve(root: File, entryName: String): File {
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
     * Validasi SEMUA entri dulu; baru tulis berkas. Satu entri berbahaya = tidak ada yang ditulis.
     * Dibatasi jumlah entri dan total ukuran (zip bomb sederhana).
     */
    fun extractZipSafely(
        zip: File,
        destDir: File,
        maxEntries: Int = MAX_ZIP_ENTRIES,
        maxTotalBytes: Long = MAX_ZIP_TOTAL_BYTES,
    ) {
        destDir.mkdirs()
        val root = destDir.canonicalFile
        ZipFile(zip).use { zf ->
            var count = 0
            val check = zf.entries()
            while (check.hasMoreElements()) {
                val e = check.nextElement()
                if (++count > maxEntries) throw IOException("Terlalu banyak entri ZIP (> $maxEntries)")
                safeResolve(root, e.name)
            }

            var total = 0L
            val entries = zf.entries()
            while (entries.hasMoreElements()) {
                val e = entries.nextElement()
                val target = safeResolve(root, e.name)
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

    private fun hex(bytes: ByteArray): String =
        buildString(bytes.size * 2) { bytes.forEach { append("%02x".format(it)) } }
}
