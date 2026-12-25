package com.vails.contract

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import java.io.File

/** Pembuat TermuxBridge untuk Android: deteksi Termux + folder bridge (bawaan aplikasi atau pilihan pengguna). */
object TermuxBridgeFactory {
    const val TERMUX_PACKAGE = "com.termux"

    /** Folder bersama yang bisa dijangkau Termux (setelah izin penyimpanan): contoh yang disarankan di UI. */
    const val SUGGESTED_SHARED_DIR = "/storage/emulated/0/Vails/bridge"

    fun create(context: Context, customDir: String? = null): TermuxBridge =
        TermuxBridge(
            baseDir = resolveDir(context, customDir),
            termuxInstalled = { isTermuxInstalled(context) },
        )

    /** null/kosong/tidak valid -> folder bawaan (`getExternalFilesDir("bridge")`). */
    fun resolveDir(context: Context, customDir: String?): File =
        if (customDirError(customDir) == null && !customDir.isNullOrBlank()) File(normalize(customDir)) else VailsFiles.bridgeDir(context)

    private fun normalize(path: String): String = path.trim().replace(Regex("^/sdcard(?=/|$)"), "/storage/emulated/0").trimEnd('/')

    /** null = kosong (bawaan) atau valid; selain itu pesan kesalahan. Hanya path absolut di penyimpanan bersama. */
    fun customDirError(customDir: String?): String? {
        val raw = customDir?.trim().orEmpty()
        if (raw.isEmpty()) return null
        if (raw.any { it.isISOControl() }) return "Path mengandung karakter kontrol"
        if (!raw.startsWith("/")) return "Path harus absolut (mis. $SUGGESTED_SHARED_DIR)"
        if (raw.split('/').any { it == ".." || it == "." }) return "Path tidak boleh memuat . atau .."
        val p = normalize(raw)
        if (!p.startsWith("/storage/")) return "Gunakan folder di penyimpanan bersama (/storage/emulated/0/…)"
        if (p.length < "/storage/emulated/0/x".length) return "Pilih sub-folder, bukan akar penyimpanan"
        return null
    }

    /** Android 11+ dan folder di penyimpanan bersama tanpa izin "Akses semua file" -> true. */
    fun needsAllFilesAccess(context: Context, customDir: String?): Boolean {
        if (customDir.isNullOrBlank() || customDirError(customDir) != null) return false
        return Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()
    }

    @Suppress("DEPRECATION")
    fun isTermuxInstalled(context: Context): Boolean = try {
        context.packageManager.getPackageInfo(TERMUX_PACKAGE, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }
}
