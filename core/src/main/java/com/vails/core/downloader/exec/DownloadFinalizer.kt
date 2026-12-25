package com.vails.core.downloader.exec

import com.vails.contract.ZipGuard
import com.vails.contract.SecurityUtils
import com.vails.core.downloader.DownloadEntry
import com.vails.core.downloader.DownloadMime
import com.vails.core.downloader.DownloadTarget
import com.vails.core.downloader.FetchedFile
import com.vails.core.downloader.UrlRules
import java.io.File
import java.io.IOException

sealed class FinalizeResult {
    /** Selesai. [commit] null bila paket Plugin dipasang langsung (tidak ada berkas keluaran). */
    data class Ok(val commit: CommitResult?, val note: String?) : FinalizeResult()

    /** Ditolak permanen (SHA salah, Zip Slip, bukan ZIP). Berkas .part harus dibuang. */
    data class Rejected(val reason: String) : FinalizeResult()

    /** Gagal menyimpan (disk penuh, izin). Berkas .part masih sah; boleh dicoba ulang. */
    data class CommitFailed(val reason: String) : FinalizeResult()
}

/**
 * Tahap akhir sebelum "selesai", urutan tetap:
 *   1. berkas ada & tidak kosong
 *   2. SHA-256 (input pengguna dan/atau manifest) harus cocok
 *   3. ZIP: periksa semua entri (anti Zip Slip, zip bomb) tanpa ekstraksi
 *   4. Plugin + metadata manifest -> pasang lewat PackageInstaller (verifikasi & ekstraksi aman ulang)
 *      selain itu -> commit ke output/MediaStore
 */
class DownloadFinalizer(
    private val committer: OutputCommitter,
    private val installer: PackageInstaller? = null,
    /** Akar virtual untuk uji Zip Slip (tidak perlu ada di disk). */
    private val zipScratch: File,
) {
    fun finalize(entry: DownloadEntry, fetched: FetchedFile, part: File): FinalizeResult {
        if (!part.isFile || part.length() == 0L) return FinalizeResult.Rejected("Berkas hasil kosong")

        val expected = listOfNotNull(
            fetched.expectedSha256?.trim()?.lowercase(),
            entry.sha256?.trim()?.lowercase(),
        ).distinct()
        if (expected.size > 1) return FinalizeResult.Rejected("SHA-256 input berbeda dengan SHA-256 di manifest")
        val sha = expected.firstOrNull()
        if (sha != null && !SecurityUtils.verifySha256(part, sha)) {
            return FinalizeResult.Rejected("SHA-256 tidak cocok — berkas dibuang")
        }

        val name = UrlRules.sanitizeName(fetched.suggestedName) ?: entry.fileName
        val mime = DownloadMime.resolve(fetched.mimeHint, name)

        val mustBeZip = entry.target == DownloadTarget.PLUGIN || fetched.packageMeta != null
        when (val v = ZipGuard.inspect(part, zipScratch)) {
            ZipGuard.Verdict.Ok -> Unit
            is ZipGuard.Verdict.Bad -> return FinalizeResult.Rejected(v.reason)
            ZipGuard.Verdict.NotZip ->
                if (mustBeZip || name.endsWith(".zip", ignoreCase = true)) {
                    return FinalizeResult.Rejected("Berkas bukan ZIP yang valid")
                }
        }

        val meta = fetched.packageMeta
        if (entry.target == DownloadTarget.PLUGIN && meta != null && installer != null) {
            if (sha == null) return FinalizeResult.Rejected("Paket plugin wajib punya SHA-256")
            return when (val r = installer.install(part, meta, sha)) {
                is InstallOutcome.Ok -> {
                    part.delete()
                    FinalizeResult.Ok(null, r.message)
                }
                is InstallOutcome.Rejected -> FinalizeResult.Rejected(r.reason)
            }
        }

        return try {
            FinalizeResult.Ok(committer.commit(part, name, mime, entry.target, entry.url), null)
        } catch (e: IOException) {
            FinalizeResult.CommitFailed("Gagal menyimpan hasil: ${e.message}")
        } catch (e: IllegalArgumentException) {
            FinalizeResult.CommitFailed("Lokasi output ditolak: ${e.message}")
        } catch (e: SecurityException) {
            FinalizeResult.CommitFailed("Izin penyimpanan ditolak")
        }
    }
}
