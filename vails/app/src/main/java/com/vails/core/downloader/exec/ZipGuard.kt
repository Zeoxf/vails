package com.vails.core.downloader.exec

import com.vails.contract.SecurityUtils
import com.vails.contract.ZipSlipException
import java.io.File
import java.io.IOException
import java.util.zip.ZipException
import java.util.zip.ZipFile

/**
 * Pemeriksaan ZIP TANPA mengekstrak (dijalankan sebelum commit): setiap nama entri diuji dengan
 * [SecurityUtils.safeResolve] terhadap akar virtual, plus batas jumlah entri, total ukuran, dan rasio
 * kompresi (zip bomb). Ekstraksi sebenarnya (PackageImporter) tetap memakai aturan yang sama.
 */
object ZipGuard {
    sealed class Verdict {
        object Ok : Verdict()
        object NotZip : Verdict()
        data class Bad(val reason: String) : Verdict()
    }

    private const val MAX_NAME_LENGTH = 512
    private const val MAX_RATIO = 1000L

    fun looksLikeZip(file: File): Boolean = try {
        file.inputStream().use { input ->
            val h = ByteArray(4)
            val n = input.read(h)
            n == 4 && h[0] == 'P'.code.toByte() && h[1] == 'K'.code.toByte() &&
                ((h[2].toInt() == 3 && h[3].toInt() == 4) || (h[2].toInt() == 5 && h[3].toInt() == 6))
        }
    } catch (e: IOException) {
        false
    }

    fun inspect(
        zip: File,
        scratchRoot: File,
        maxEntries: Int = SecurityUtils.MAX_ZIP_ENTRIES,
        maxTotalBytes: Long = SecurityUtils.MAX_ZIP_TOTAL_BYTES,
    ): Verdict {
        if (!looksLikeZip(zip)) return Verdict.NotZip
        return try {
            ZipFile(zip).use { zf ->
                var count = 0
                var total = 0L
                val entries = zf.entries()
                while (entries.hasMoreElements()) {
                    val e = entries.nextElement()
                    if (++count > maxEntries) return Verdict.Bad("Terlalu banyak entri ZIP (> $maxEntries)")
                    val name = e.name
                    if (name.length > MAX_NAME_LENGTH) return Verdict.Bad("Nama entri ZIP terlalu panjang")
                    if (name.any { it.isISOControl() }) return Verdict.Bad("Nama entri ZIP berisi karakter kontrol")
                    try {
                        SecurityUtils.safeResolve(scratchRoot, name)
                    } catch (ex: ZipSlipException) {
                        return Verdict.Bad("Entri ZIP berbahaya (Zip Slip): ${name.take(80)}")
                    }
                    if (e.size >= 0) {
                        total += e.size
                        if (total > maxTotalBytes) return Verdict.Bad("Ukuran hasil ekstraksi melebihi batas")
                        if (e.compressedSize > 0 && e.size / e.compressedSize > MAX_RATIO) {
                            return Verdict.Bad("Rasio kompresi mencurigakan (zip bomb): ${name.take(80)}")
                        }
                    }
                }
            }
            Verdict.Ok
        } catch (e: ZipException) {
            Verdict.Bad("ZIP rusak: ${e.message}")
        } catch (e: IOException) {
            Verdict.Bad("ZIP tidak terbaca: ${e.message}")
        }
    }
}
