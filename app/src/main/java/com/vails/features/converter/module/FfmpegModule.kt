package com.vails.features.converter.module

import android.content.Context
import android.net.Uri
import android.os.Build
import com.vails.contract.ImportResult
import com.vails.contract.JsonInstalledRegistry
import com.vails.contract.PackageImporter
import com.vails.contract.SecurityUtils
import com.vails.contract.VailsFiles
import java.io.File
import java.util.zip.ZipFile

enum class ModuleState(val label: String) {
    NOT_INSTALLED("Belum terpasang"),
    READY("Terpasang"),
    CORRUPT("Rusak — pasang ulang"),
    ABI_UNSUPPORTED("Tidak cocok dengan CPU perangkat"),
}

data class ModuleStatus(val state: ModuleState, val versionCode: Long = 0, val detail: String = "")

sealed class InstallOutcome {
    data class Installed(val versionCode: Long, val files: Int) : InstallOutcome()
    data class Rejected(val reason: String) : InstallOutcome()
}

/** Pemasangan, deteksi, verifikasi, dan pencopotan modul FFmpeg opsional (`packs/ffmpeg`). */
object FfmpegModule {
    const val ID = "ffmpeg"

    fun dir(context: Context) = File(VailsFiles.packsDir(context), ID)
    private fun registry(context: Context) = JsonInstalledRegistry(File(context.filesDir, "installed_packages.json"))

    /** Cek cepat (dipakai router): manifest sah, ABI cocok, berkas entri ada. Tanpa hash penuh. */
    fun status(context: Context, supportedAbis: List<String> = Build.SUPPORTED_ABIS.toList()): ModuleStatus {
        val root = dir(context)
        val manifestFile = File(root, ModuleManifest.FILE_NAME)
        if (!manifestFile.isFile) return ModuleStatus(ModuleState.NOT_INSTALLED)
        val m = try { ModuleManifest.parse(manifestFile.readText()) } catch (e: IllegalArgumentException) {
            return ModuleStatus(ModuleState.CORRUPT, detail = e.message ?: "")
        }
        val entry = m.entryFor(supportedAbis) ?: return ModuleStatus(ModuleState.ABI_UNSUPPORTED, m.versionCode, "Paket: ${m.abis.keys.joinToString()}")
        return if (File(root, entry.second).isFile) ModuleStatus(ModuleState.READY, m.versionCode, entry.first)
        else ModuleStatus(ModuleState.CORRUPT, m.versionCode, "Berkas ${entry.second} hilang")
    }

    fun isReady(context: Context) = status(context).state == ModuleState.READY

    /** Verifikasi penuh: hash setiap berkas terhadap module.json. Mahal; dipanggil atas permintaan pengguna. */
    fun verify(context: Context): ModuleStatus {
        val base = status(context)
        if (base.state != ModuleState.READY) return base
        val root = dir(context)
        val m = ModuleManifest.parse(File(root, ModuleManifest.FILE_NAME).readText())
        for ((path, sha) in m.files) {
            val f = File(root, path)
            if (!f.isFile || !SecurityUtils.verifySha256(f, sha)) return ModuleStatus(ModuleState.CORRUPT, m.versionCode, "Checksum tidak cocok: $path")
        }
        return base.copy(detail = "${m.files.size} berkas terverifikasi")
    }

    /**
     * Pasang dari [zipUri]. [expectedSha256] = checksum ZIP dari penerbit (wajib).
     * Urutan: salin ke cache → periksa module.json di dalam ZIP → impor aman (SHA-256 + anti Zip Slip + atomik)
     * → verifikasi hash tiap berkas → bila gagal, paket dihapus (tidak ada setengah terpasang).
     */
    fun install(context: Context, zipUri: Uri, expectedSha256: String): InstallOutcome {
        val tmp = File(context.cacheDir, "ffmpeg-import.zip")
        try {
            (context.contentResolver.openInputStream(zipUri) ?: return InstallOutcome.Rejected("Berkas tidak bisa dibuka")).use { i ->
                tmp.outputStream().use { o -> i.copyTo(o) }
            }
            val manifest = try {
                ZipFile(tmp).use { z ->
                    val e = z.getEntry(ModuleManifest.FILE_NAME) ?: return InstallOutcome.Rejected("module.json tidak ada di akar ZIP")
                    ModuleManifest.parse(z.getInputStream(e).bufferedReader().readText())
                }
            } catch (e: IllegalArgumentException) { return InstallOutcome.Rejected(e.message ?: "module.json tidak valid") }
            catch (e: java.io.IOException) { return InstallOutcome.Rejected("ZIP tidak valid") }
            if (manifest.id != ID) return InstallOutcome.Rejected("Paket ini untuk '${manifest.id}', bukan $ID")
            if (manifest.entryFor(Build.SUPPORTED_ABIS.toList()) == null)
                return InstallOutcome.Rejected("Paket hanya untuk ${manifest.abis.keys.joinToString()}; perangkat: ${Build.SUPPORTED_ABIS.first()}")

            when (val r = PackageImporter(VailsFiles.packsDir(context), registry(context)).importZip(tmp, ID, manifest.versionCode, expectedSha256.trim().lowercase())) {
                is ImportResult.Rejected -> return InstallOutcome.Rejected(r.reason)
                is ImportResult.Success -> {
                    val check = verify(context)
                    if (check.state != ModuleState.READY) { uninstall(context); return InstallOutcome.Rejected("Verifikasi gagal: ${check.detail}") }
                    return InstallOutcome.Installed(manifest.versionCode, r.fileCount)
                }
            }
        } finally { tmp.delete() }
    }

    fun uninstall(context: Context) { dir(context).deleteRecursively() }
}
