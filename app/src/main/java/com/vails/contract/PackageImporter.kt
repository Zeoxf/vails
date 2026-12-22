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
        if (EngineStore.canonical(packageId) == EngineStore.ID) return ImportResult.Rejected("ID ${EngineStore.ID} hanya untuk pemasang mesin")
        registry.get(packageId)?.let { current ->
            if (versionCode < current) return ImportResult.Rejected("Downgrade ditolak ($versionCode < $current)")
        }
        if (!SecurityUtils.isValidSha256(expectedSha256)) return ImportResult.Rejected("SHA-256 wajib diisi (64 karakter hex)")
        if (!zip.isFile) return ImportResult.Rejected("Berkas ZIP tidak ditemukan")
        if (!SecurityUtils.verifySha256(zip, expectedSha256)) {
            return ImportResult.Rejected("SHA-256 tidak cocok — paket ditolak")
        }

        if (EngineFiles.isEngineArchive(zip)) {
            return ImportResult.Rejected("Ini arsip mesin FFmpeg; pasang lewat Impor Paket → Paket yang Didukung")
        }

        packsDir.mkdirs()
        val staging = File(packsDir, ".staging-$packageId")
        val dest = File(packsDir, packageId)
        return try {
            staging.deleteRecursively()
            SecurityUtils.extractZipSafely(zip, staging)
            val count = staging.walkTopDown().count { it.isFile }
            // Versi lama disisihkan dulu agar bisa dikembalikan bila commit gagal.
            val backup = File(packsDir, ".backup-$packageId").apply { deleteRecursively() }
            val had = dest.isDirectory
            if (had && !dest.renameTo(backup)) return ImportResult.Rejected("Folder lama tidak bisa dipindahkan")
            var committed = false
            try {
                if (!staging.renameTo(dest)) return ImportResult.Rejected("Gagal memindahkan hasil ekstraksi")
                registry.put(packageId, versionCode)
                committed = true
                ImportResult.Success(packageId, dest, count)
            } finally {
                if (committed) backup.deleteRecursively()
                else { dest.deleteRecursively(); if (had) backup.renameTo(dest) }
            }
        } catch (e: ZipSlipException) {
            ImportResult.Rejected("ZIP berbahaya ditolak (Zip Slip): ${e.message}", e)
        } catch (e: IOException) {
            ImportResult.Rejected("ZIP tidak valid / terlalu besar: ${e.message}", e)
        } finally {
            staging.deleteRecursively()
        }
    }

    /** Copot paket biasa beserta sisa staging/backup. */
    fun uninstall(packageId: String): Boolean {
        if (!ID_RE.matches(packageId) || EngineStore.canonical(packageId) == EngineStore.ID) return false
        val dirs = listOf(packageId, ".staging-$packageId", ".backup-$packageId").map { File(packsDir, it) }
        val existed = dirs.first().exists() || registry.get(packageId) != null
        if (!dirs.all { it.deleteRecursively() }) return false
        (registry as? JsonInstalledRegistry)?.remove(packageId)
        return existed
    }

    companion object {
        private val ID_RE = Regex("^[a-z0-9][a-z0-9._-]{0,63}$")
    }
}
