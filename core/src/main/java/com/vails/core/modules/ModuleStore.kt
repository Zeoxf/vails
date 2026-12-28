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
    enum class Module(val id: String, val title: String) {
        ART("art", "Vails Art"),
        CONVERTER("converter", "Vails Converter"),
        EDITOR("editor", "Vails Editor");

        val pkg get() = "com.vails.pkg.$id"
        val prefix get() = "com.vails.features.$id."
        val asset get() = "Vails-" + id.replaceFirstChar { it.uppercase() } + ".vmod"
    }

    fun of(className: String) = Module.values().firstOrNull { className.startsWith(it.prefix) }

    private const val MAX_BYTES = 40L * 1024 * 1024
    private val loaders = HashMap<Module, ClassLoader>()

    private fun file(c: Context, m: Module) = File(File(c.filesDir, "modules"), "${m.id}.apk")

    fun isInstalled(c: Context, m: Module) = file(c, m).isFile

    /** Pemuat kelas modul; null bila belum ada atau tidak lagi cocok (mis. setelah Vails diperbarui). */
    @Synchronized
    fun loader(c: Context, m: Module): ClassLoader? {
        loaders[m]?.let { return it }
        val f = file(c, m)
        if (Build.VERSION.SDK_INT < 28 || !f.isFile || check(c, f, m) != null) return null
        return DexClassLoader(f.path, c.codeCacheDir.path, null, c.classLoader).also { loaders[m] = it }
    }

    // Beberapa versi Android hanya mengisi tanda tangan berkas bila GET_SIGNATURES ikut diminta.
    @Suppress("DEPRECATION")
    internal fun signers(c: Context, pkg: String?, path: String?): Set<String> {
        val flags = PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        val pm = c.packageManager
        val info = if (path != null) pm.getPackageArchiveInfo(path, flags) else pm.getPackageInfo(pkg!!, flags)
        val certs = info?.signingInfo?.apkContentsSigners?.takeIf { it.isNotEmpty() } ?: info?.signatures
        return certs?.map { it.toCharsString() }?.toSet().orEmpty()
    }

    private fun short(cert: String) =
        java.security.MessageDigest.getInstance("SHA-256")
            .digest(android.content.pm.Signature(cert).toByteArray())
            .take(4).joinToString("") { "%02X".format(it) }

    /** Null bila sah; selain itu alasan penolakan. */
    private fun check(c: Context, f: File, m: Module): String? {
        if (Build.VERSION.SDK_INT < 28) return "Butuh Android 9 ke atas"
        val info = c.packageManager.getPackageArchiveInfo(f.path, 0) ?: return "Bukan berkas modul"
        if (info.packageName != m.pkg) return "Bukan modul ${m.title}"
        val mine = c.packageManager.getPackageInfo(c.packageName, 0).versionName
        if (info.versionName != mine) return "Versi modul ${info.versionName} tidak cocok dengan Vails $mine"
        val own = signers(c, c.packageName, null)
        val theirs = signers(c, null, f.path)
        if (own.isEmpty() || theirs.isEmpty()) return "Tanda tangan tidak bisa dibaca di perangkat ini"
        if (theirs != own) return "Tanda tangan modul tidak cocok (app ${short(own.first())}, modul ${short(theirs.first())})"
        return null
    }

    /** Salin, kunci baca-saja, verifikasi, lalu aktifkan. Null bila berhasil. Jalankan di luar thread utama. */
    fun install(c: Context, m: Module, input: InputStream): String? {
        val target = file(c, m)
        target.parentFile!!.mkdirs()
        val part = File(target.parentFile, "${m.id}.part.apk")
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
            check(c, part, m)?.let { return it }
            if (!part.renameTo(target)) return "Gagal menyimpan modul"
            return null
        } finally {
            part.delete()
        }
    }

    fun remove(c: Context, m: Module) {
        file(c, m).delete()
    }

    /** Proses dimulai ulang agar kelas modul lama tidak tertinggal di memori. */
    fun restart(activity: Activity) {
        val i = activity.packageManager.getLaunchIntentForPackage(activity.packageName) ?: return
        activity.startActivity(android.content.Intent.makeRestartActivityTask(i.component))
        Runtime.getRuntime().exit(0)
    }
}
