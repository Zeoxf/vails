package com.vails.core.downloader.exec

import com.vails.contract.ImportResult
import com.vails.contract.PackageImporter
import com.vails.core.downloader.PackageMeta
import java.io.File

sealed class InstallOutcome {
    data class Ok(val message: String) : InstallOutcome()
    data class Rejected(val reason: String) : InstallOutcome()
}

/** Pemasangan paket hasil unduhan (target Plugin). Implementasi nyata memakai contract.PackageImporter. */
interface PackageInstaller {
    fun install(zip: File, meta: PackageMeta, sha256: String): InstallOutcome
}

class ContractPackageInstaller(private val importer: PackageImporter) : PackageInstaller {
    override fun install(zip: File, meta: PackageMeta, sha256: String): InstallOutcome =
        when (val r = importer.importZip(zip, meta.id, meta.versionCode, sha256, meta.spec)) {
            is ImportResult.Success -> InstallOutcome.Ok("Paket terpasang: ${r.packageId} (${r.fileCount} berkas)")
            is ImportResult.Rejected -> InstallOutcome.Rejected(r.reason)
        }
}
