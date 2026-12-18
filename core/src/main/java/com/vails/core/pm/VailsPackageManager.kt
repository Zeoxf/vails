package com.vails.core.pm

import android.content.Context
import android.content.Intent
import android.os.Build
import com.vails.core.VailsConfig
import com.vails.core.downloader.HttpFetcher
import com.vails.core.provider.VailsFiles
import com.vails.core.security.ChecksumMismatchException
import com.vails.core.security.SafeZip
import com.vails.core.security.Sha256
import java.io.File

enum class PackageStatus { NOT_INSTALLED, UPDATE_AVAILABLE, UP_TO_DATE }

data class ManifestResult(val manifest: ReleaseManifest, val fromCache: Boolean)

/** Package Manager Vails (bukan android.content.pm.PackageManager). */
class VailsPackageManager(private val context: Context) {

    private val store = InstalledStore(context)
    private val manifestCache = File(context.filesDir, "manifest_cache.json")

    /** Coba jaringan dulu; jika gagal pakai cache lokal (mode offline). */
    fun loadManifest(): ManifestResult {
        try {
            val text = HttpFetcher.fetchText(VailsConfig.MANIFEST_URL)
            val manifest = ManifestParser.parse(text) // validasi dulu sebelum di-cache
            manifestCache.writeText(text)
            return ManifestResult(manifest, fromCache = false)
        } catch (e: Exception) {
            if (manifestCache.exists()) {
                return ManifestResult(ManifestParser.parse(manifestCache.readText()), fromCache = true)
            }
            throw e
        }
    }

    fun installedVersion(p: ManifestPackage): Long? = when (p.type) {
        PackageType.APK -> apkVersionCode(p.packageName!!)
        PackageType.ZIP -> store.get(p.id)
    }

    fun statusOf(p: ManifestPackage): PackageStatus {
        val installed = installedVersion(p) ?: return PackageStatus.NOT_INSTALLED
        return if (installed < p.versionCode) PackageStatus.UPDATE_AVAILABLE else PackageStatus.UP_TO_DATE
    }

    /** Unduh ke cacheDir/<id>.part lalu verifikasi SHA-256. Berkas dihapus jika gagal. */
    fun downloadVerified(p: ManifestPackage, onProgress: (Long, Long) -> Unit = { _, _ -> }): File {
        val part = File(context.cacheDir, "${p.id}.part")
        try {
            HttpFetcher.download(p.url, part, onProgress)
            if (!Sha256.verify(part, p.sha256)) {
                throw ChecksumMismatchException("SHA-256 ${p.name} tidak cocok — berkas ditolak")
            }
        } catch (e: Exception) {
            part.delete()
            throw e
        }
        return part
    }

    /** Ekstrak ZIP (sudah terverifikasi) ke filesDir/packs/<id> lewat SafeZip, lalu bersihkan cache. */
    fun installZip(p: ManifestPackage, verified: File) {
        val packs = File(context.filesDir, "packs").apply { mkdirs() }
        val staging = File(packs, ".staging-${p.id}")
        val dest = File(packs, p.id)
        try {
            staging.deleteRecursively()
            SafeZip.extract(verified, staging)
            dest.deleteRecursively()
            if (!staging.renameTo(dest)) throw java.io.IOException("Gagal memindahkan hasil ekstraksi")
            store.put(p.id, p.versionCode)
        } finally {
            staging.deleteRecursively()
            verified.delete()
        }
    }

    /** Menyiapkan Intent installer sistem untuk APK yang sudah terverifikasi. */
    fun prepareApkInstall(p: ManifestPackage, verified: File): Intent {
        val dir = File(context.cacheDir, "apk").apply { mkdirs() }
        val apk = File(dir, "${p.id}.apk")
        apk.delete()
        if (!verified.renameTo(apk)) {
            verified.copyTo(apk, overwrite = true)
            verified.delete()
        }
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(VailsFiles.uriFor(context, apk), APK_MIME)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /** Hapus sisa unduhan (*.part dan apk/) dari cacheDir. */
    fun cleanCache() {
        context.cacheDir.listFiles { f -> f.isFile && f.name.endsWith(".part") }?.forEach { it.delete() }
        File(context.cacheDir, "apk").deleteRecursively()
    }

    @Suppress("DEPRECATION")
    private fun apkVersionCode(packageName: String): Long? = try {
        val info = context.packageManager.getPackageInfo(packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
    } catch (e: android.content.pm.PackageManager.NameNotFoundException) {
        null
    }

    companion object {
        const val APK_MIME = "application/vnd.android.package-archive"
    }
}
