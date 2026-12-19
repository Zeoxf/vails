package com.vails.contract

import java.io.File
import java.io.IOException

/** Catatan paket terpasang (id -> versionCode). */
interface InstalledRegistry {
    fun get(id: String): Long?
    fun put(id: String, versionCode: Long)
}

sealed class ImportResult {
    data class Success(val packageId: String, val installedDir: File, val fileCount: Int) : ImportResult()
    data class Rejected(val reason: String, val cause: Throwable? = null) : ImportResult()
}

/**
 * Alur impor paket ZIP:
 *  1. validasi id/versi  2. SHA-256 WAJIB cocok  3. ekstrak lewat SecurityUtils (anti Zip Slip)
 *  ke staging  4. pindahkan atomik ke packs/<id>  5. catat di registry.
 * Gagal di langkah mana pun = tidak ada paket setengah jadi.
 */
class PackageImporter(
    private val packsDir: File,
    private val registry: InstalledRegistry,
) {
    fun importZip(zip: File, packageId: String, versionCode: Long, expectedSha256: String): ImportResult {
        if (!ID_RE.matches(packageId)) return ImportResult.Rejected("ID paket tidak valid (a-z, 0-9, titik, minus, underscore)")
        if (versionCode < 1) return ImportResult.Rejected("versionCode harus >= 1")
        registry.get(packageId)?.let { current ->
            if (versionCode < current) return ImportResult.Rejected("Downgrade ditolak ($versionCode < $current)")
        }
        if (!SecurityUtils.isValidSha256(expectedSha256)) return ImportResult.Rejected("SHA-256 wajib diisi (64 karakter hex)")
        if (!zip.isFile) return ImportResult.Rejected("Berkas ZIP tidak ditemukan")
        if (!SecurityUtils.verifySha256(zip, expectedSha256)) {
            return ImportResult.Rejected("SHA-256 tidak cocok — paket ditolak")
        }

        packsDir.mkdirs()
        val staging = File(packsDir, ".staging-$packageId")
        val dest = File(packsDir, packageId)
        return try {
            staging.deleteRecursively()
            SecurityUtils.extractZipSafely(zip, staging)
            val count = staging.walkTopDown().count { it.isFile }
            dest.deleteRecursively()
            if (!staging.renameTo(dest)) {
                ImportResult.Rejected("Gagal memindahkan hasil ekstraksi")
            } else {
                registry.put(packageId, versionCode)
                ImportResult.Success(packageId, dest, count)
            }
        } catch (e: ZipSlipException) {
            ImportResult.Rejected("ZIP berbahaya ditolak (Zip Slip): ${e.message}", e)
        } catch (e: IOException) {
            ImportResult.Rejected("ZIP tidak valid / terlalu besar: ${e.message}", e)
        } finally {
            staging.deleteRecursively()
        }
    }

    companion object {
        private val ID_RE = Regex("^[a-z0-9][a-z0-9._-]{0,63}$")
    }
}
