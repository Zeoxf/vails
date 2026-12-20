package com.vails.core.theme

import com.vails.contract.SecurityUtils
import java.io.File

/**
 * Kebijakan path untuk theme pack. Dua lapis:
 *  1. [isSafeRelative] — pemeriksaan sintaks murni (dipakai parser, tanpa akses disk);
 *  2. [resolveAsset]   — resolusi nyata ke berkas di dalam folder pack (canonical, anti traversal
 *     & symlink escape lewat [SecurityUtils.safeResolve]) + whitelist ekstensi + batas ukuran.
 */
object ThemePaths {
    val FONT_EXT = setOf("ttf", "otf")
    val IMAGE_EXT = setOf("png", "webp", "jpg", "jpeg")
    /** Ekstensi yang boleh ada di dalam pack (selain theme.md). Selain ini = pack ditolak. */
    val ALLOWED_EXT = FONT_EXT + IMAGE_EXT + setOf("md", "txt", "json")

    const val MAX_FONT_BYTES = 8L * 1024 * 1024
    const val MAX_IMAGE_BYTES = 4L * 1024 * 1024
    const val THEME_FILE = "theme.md"

    private val ID_REGEX = Regex("^[a-z0-9][a-z0-9._-]{1,47}$")

    fun isValidId(id: String): Boolean = ID_REGEX.matches(id) && !id.contains("..")

    fun extensionOf(path: String): String = path.substringAfterLast('.', "").lowercase()

    /** true bila [path] relatif, tanpa traversal/absolut/drive/backslash/NUL, panjang wajar. */
    fun isSafeRelative(path: String): Boolean {
        if (path.isEmpty() || path.length > 120) return false
        if (path.contains('\u0000') || path.contains('\\') || path.contains(':')) return false
        if (path.startsWith("/") || path.startsWith("~")) return false
        return path.split('/').none { it.isEmpty() || it == ".." || it == "." }
    }

    /**
     * Berkas aset di dalam [packDir], atau null bila tidak aman / tidak ada / terlalu besar /
     * ekstensi salah. Tidak pernah melempar.
     */
    fun resolveAsset(packDir: File, relative: String, allowedExt: Set<String>, maxBytes: Long): File? {
        if (!isSafeRelative(relative)) return null
        if (extensionOf(relative) !in allowedExt) return null
        return try {
            val f = SecurityUtils.safeResolve(packDir, relative)
            if (f.isFile && f.length() in 1..maxBytes) f else null
        } catch (e: Exception) { // ZipSlipException (SecurityException), IOException
            null
        }
    }
}
