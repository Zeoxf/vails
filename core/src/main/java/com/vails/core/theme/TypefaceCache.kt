package com.vails.core.theme

import android.graphics.Typeface
import com.vails.contract.FontRef
import java.io.File

/**
 * Cache Typeface per tema. Urutan: berkas TTF/OTF kustom di dalam pack (hanya via
 * [ThemePaths.resolveAsset]) → fallback family sistem. Kegagalan memuat (berkas rusak, terlalu besar,
 * path tidak aman) tidak pernah melempar: hasil fallback ikut di-cache agar tidak dicoba berulang.
 * Instans baru dibuat tiap pergantian tema, jadi tidak perlu eviction.
 */
class TypefaceCache(private val packDir: File?) {

    class Loaded(val typeface: Typeface, val custom: Boolean)

    private val cache = HashMap<String, Loaded>()

    @Synchronized
    fun load(ref: FontRef): Loaded {
        val key = "${ref.file}|${ref.systemFamily}|${ref.bold}|${ref.italic}"
        return cache.getOrPut(key) { create(ref) }
    }

    private fun styleOf(ref: FontRef): Int = when {
        ref.bold && ref.italic -> Typeface.BOLD_ITALIC
        ref.bold -> Typeface.BOLD
        ref.italic -> Typeface.ITALIC
        else -> Typeface.NORMAL
    }

    private fun create(ref: FontRef): Loaded {
        val style = styleOf(ref)
        val dir = packDir
        val rel = ref.file
        if (dir != null && rel != null) {
            val f = ThemePaths.resolveAsset(dir, rel, ThemePaths.FONT_EXT, ThemePaths.MAX_FONT_BYTES)
            if (f != null) {
                try {
                    val tf = Typeface.createFromFile(f)
                    return Loaded(if (style == Typeface.NORMAL) tf else Typeface.create(tf, style), true)
                } catch (e: Exception) {
                    // jatuh ke fallback sistem
                }
            }
        }
        AppFont.forFamily(ref.systemFamily, ref.bold)?.let {
            return Loaded(if (ref.italic) Typeface.create(it, style) else it, false)
        }
        return Loaded(Typeface.create(ref.systemFamily, style), false)
    }
}
