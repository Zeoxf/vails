package com.vails.core.modules

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import dalvik.system.DexClassLoader
import java.io.File
import java.io.InputStream

/**
 * Modul unduhan (percobaan: Art). Berkas modul adalah APK yang tidak dipasang; hanya diterima bila
 * bertanda tangan sama dengan Vails dan versinya sama. Disimpan baca-saja di penyimpanan pribadi.
 */
object ModuleStore {
    private const val PKG = "com.vails.pkg.art"
    private const val MAX_BYTES = 40L * 1024 * 1024
    @Volatile private var loader: ClassLoader? = null

    private fun file(c: Context) = File(File(c.filesDir, "modules"), "art.apk")

    fun isInstalled(c: Context) = file(c).isFile

    /** Pemuat kelas modul; null bila belum ada atau tidak lagi cocok (mis. setelah Vails diperbarui). */
    @Synchronized
    fun loader(c: Context): ClassLoader? {
        loader?.let { return it }
        val f = file(c)
        if (Build.VERSION.SDK_INT < 28 || !f.isFile || check(c, f) != null) return null
        return DexClassLoader(f.path, c.codeCacheDir.path, null, c.classLoader).also { loader = it }
    }

    private fun signers(c: Context, pkg: String?, path: String?): Set<String> {
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val pm = c.packageManager
        val info = if (path != null) pm.getPackageArchiveInfo(path, flags) else pm.getPackageInfo(pkg!!, flags)
        return info?.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet().orEmpty()
    }

    /** Null bila sah; selain itu alasan penolakan. */
    private fun check(c: Context, f: File): String? {
        if (Build.VERSION.SDK_INT < 28) return "Butuh Android 9 ke atas"
        val info = c.packageManager.getPackageArchiveInfo(f.path, 0) ?: return "Bukan berkas modul"
        if (info.packageName != PKG) return "Bukan modul Art"
        val mine = c.packageManager.getPackageInfo(c.packageName, 0).versionName
        if (info.versionName != mine) return "Versi modul ${info.versionName} tidak cocok dengan Vails $mine"
        val own = signers(c, c.packageName, null)
        if (own.isEmpty() || signers(c, null, f.path) != own) return "Tanda tangan modul tidak cocok"
        return null
    }

    /** Salin, kunci baca-saja, verifikasi, lalu aktifkan. Null bila berhasil. Jalankan di luar thread utama. */
    fun install(c: Context, input: InputStream): String? {
        val target = file(c)
        target.parentFile!!.mkdirs()
        val part = File(target.parentFile, "art.part.apk")
        part.delete()
        try {
            part.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_BYTES) return "Berkas terlalu besar"
                    out.write(buf, 0, n)
                }
            }
            part.setReadOnly()
            check(c, part)?.let { return it }
            if (!part.renameTo(target)) return "Gagal menyimpan modul"
            return null
        } finally {
            part.delete()
        }
    }

    fun remove(c: Context) {
        file(c).delete()
    }

    /** Proses dimulai ulang agar kelas modul lama tidak tertinggal di memori. */
    fun restart(activity: Activity) {
        val i = activity.packageManager.getLaunchIntentForPackage(activity.packageName) ?: return
        activity.startActivity(android.content.Intent.makeRestartActivityTask(i.component))
        Runtime.getRuntime().exit(0)
    }
}
