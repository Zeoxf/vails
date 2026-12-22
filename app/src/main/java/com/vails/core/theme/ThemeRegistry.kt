package com.vails.core.theme

import android.content.Context
import com.vails.contract.SecurityUtils
import com.vails.contract.VailsThemeDefaults
import com.vails.contract.VailsThemeSpec
import java.io.File
import java.io.IOException

/** Satu tema yang tersedia. [dir] = folder pack (null untuk tema bawaan dari assets). */
class ThemeEntry(
    val spec: VailsThemeSpec,
    val dir: File?,
    val builtin: Boolean,
    val warnings: List<String>,
)

/**
 * Daftar tema: bawaan (`assets/themes/<id>/theme.md`) + terpasang (`filesDir/themes/<id>/theme.md`).
 * Tema bawaan "vails-midnight" SELALU ada: bila asset hilang/rusak, dibuat dari [VailsThemeDefaults].
 * Tema terpasang yang rusak dilewati (tidak pernah membuat aplikasi gagal start).
 */
class ThemeRegistry internal constructor(
    private val root: () -> File,
    private val assetIds: () -> List<String>,
    private val assetText: (String) -> String,
) {
    constructor(context: Context) : this(
        { File(context.filesDir, "themes") },
        { context.assets.list(ASSET_DIR)?.toList().orEmpty() },
        { id -> context.assets.open("$ASSET_DIR/$id/${ThemePaths.THEME_FILE}").bufferedReader().use { it.readText() } },
    )


    sealed class InstallResult {
        data class Ok(val entry: ThemeEntry) : InstallResult()
        data class Error(val reason: String) : InstallResult()
    }

    val themesDir: File get() = root()

    fun scan(): List<ThemeEntry> {
        val builtin = builtinEntries()
        val out = ArrayList<ThemeEntry>(builtin)
        val taken = builtin.map { it.spec.id }.toHashSet()
        themesDir.listFiles()?.sortedBy { it.name }?.forEach { dir ->
            if (!dir.isDirectory || !ThemePaths.isValidId(dir.name) || dir.name in taken) return@forEach
            val ok = readTheme(File(dir, ThemePaths.THEME_FILE)) ?: return@forEach
            if (ok.spec.id != dir.name) return@forEach
            out += ThemeEntry(ok.spec, dir, false, ok.warnings)
            taken += dir.name
        }
        return out
    }

    fun find(id: String): ThemeEntry? = scan().firstOrNull { it.spec.id == id }

    fun default(): ThemeEntry = find(VailsThemeDefaults.ID) ?: defaultEntry()

    // ------------------------------------------------------------------ instalasi

    fun installMd(text: String): InstallResult {
        val parsed = ThemeMdParser.parse(text)
        if (parsed is ThemeMdParser.Result.Error) return InstallResult.Error(parsed.reason)
        val ok = parsed as ThemeMdParser.Result.Ok
        if (isBuiltinId(ok.spec.id)) return InstallResult.Error("ID \"${ok.spec.id}\" dipakai tema bawaan")
        return try {
            val dir = File(themesDir, ok.spec.id)
            if (!SecurityUtils.isInside(themesDir, dir)) return InstallResult.Error("ID tema tidak aman")
            dir.mkdirs()
            writeAtomic(File(dir, ThemePaths.THEME_FILE), text)
            InstallResult.Ok(ThemeEntry(ok.spec, dir, false, ok.warnings))
        } catch (e: Exception) {
            InstallResult.Error("Gagal menyimpan tema: ${e.message}")
        }
    }

    /** Salin pack yang SUDAH tervalidasi ([ThemeImporter]) dari [srcRoot] ke themes/<id>. */
    internal fun installFromDir(srcRoot: File, spec: VailsThemeSpec, warnings: List<String>): InstallResult {
        if (isBuiltinId(spec.id)) return InstallResult.Error("ID \"${spec.id}\" dipakai tema bawaan")
        return try {
            val dest = File(themesDir, spec.id)
            if (!SecurityUtils.isInside(themesDir, dest)) return InstallResult.Error("ID tema tidak aman")
            // Salin ke folder sementara dulu agar tema lama utuh bila penyalinan gagal.
            val next = File(themesDir, ".next-${spec.id}").apply { deleteRecursively() }
            val old = File(themesDir, ".old-${spec.id}").apply { deleteRecursively() }
            try {
                srcRoot.copyRecursively(next, overwrite = true)
                if (dest.exists() && !dest.renameTo(old)) throw IOException("tema lama tidak bisa dipindahkan")
                if (!next.renameTo(dest)) {
                    old.renameTo(dest)
                    throw IOException("tema baru tidak bisa dipindahkan")
                }
            } finally {
                next.deleteRecursively()
                old.deleteRecursively()
            }
            InstallResult.Ok(ThemeEntry(spec, dest, false, warnings))
        } catch (e: Exception) {
            InstallResult.Error("Gagal memasang pack: ${e.message}")
        }
    }

    /** Hapus tema TERPASANG. Tema bawaan tidak bisa dihapus. */
    fun delete(id: String): Boolean {
        if (isBuiltinId(id) || !ThemePaths.isValidId(id)) return false
        val dir = File(themesDir, id)
        if (!dir.isDirectory || !SecurityUtils.isInside(themesDir, dir)) return false
        return dir.deleteRecursively()
    }

    // ------------------------------------------------------------------ internal

    fun isBuiltinId(id: String): Boolean = builtinEntries().any { it.spec.id == id }

    private fun builtinEntries(): List<ThemeEntry> {
        val list = ArrayList<ThemeEntry>()
        val ids = try { assetIds() } catch (e: Exception) { emptyList() }
        for (id in ids.sorted()) {
            val text = try {
                assetText(id)
            } catch (e: Exception) {
                continue
            }
            val r = ThemeMdParser.parse(text)
            if (r is ThemeMdParser.Result.Ok && r.spec.id == id && ThemePaths.isValidId(id)) {
                list += ThemeEntry(r.spec, null, true, r.warnings)
            }
        }
        if (list.none { it.spec.id == VailsThemeDefaults.ID }) list += defaultEntry()
        // Default selalu pertama.
        return list.sortedBy { if (it.spec.id == VailsThemeDefaults.ID) 0 else 1 }
    }

    private fun defaultEntry() = ThemeEntry(VailsThemeDefaults.spec, null, true, emptyList())

    private fun readTheme(file: File): ThemeMdParser.Result.Ok? {
        if (!file.isFile || file.length() > ThemeMdParser.MAX_BYTES) return null
        return try {
            ThemeMdParser.parse(file.readText()) as? ThemeMdParser.Result.Ok
        } catch (e: Exception) {
            null
        }
    }

    private fun writeAtomic(target: File, text: String) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeText(text)
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
            target.writeText(text)
            tmp.delete()
        }
    }

    companion object {
        const val ASSET_DIR = "themes"
    }
}

/** Tema aktif tersimpan di SharedPreferences "vails" (file yang sama dengan [com.vails.core.RouterPrefs]). */
object ThemePrefs {
    private const val FILE = "vails"
    private const val KEY = "theme_id"

    fun load(context: Context): String =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null) ?: VailsThemeDefaults.ID

    fun save(context: Context, id: String) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, id).apply()
    }

    private const val K_FOLLOW = "theme_follow_system"
    private const val K_DARK = "theme_slot_dark"
    private const val K_LIGHT = "theme_slot_light"
    const val DEFAULT_LIGHT_ID = "vails-daylight"

    private fun prefs(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** true = tema mengikuti mode gelap/terang sistem (HP). Default mati agar pilihan lama pengguna tidak berubah. */
    fun followSystem(c: Context): Boolean = prefs(c).getBoolean(K_FOLLOW, false)
    fun setFollowSystem(c: Context, on: Boolean) = prefs(c).edit().putBoolean(K_FOLLOW, on).apply()

    /** Tema untuk mode gelap / terang saat [followSystem] aktif. */
    fun slot(c: Context, dark: Boolean): String =
        prefs(c).getString(if (dark) K_DARK else K_LIGHT, null) ?: if (dark) VailsThemeDefaults.ID else DEFAULT_LIGHT_ID

    fun setSlot(c: Context, dark: Boolean, id: String) =
        prefs(c).edit().putString(if (dark) K_DARK else K_LIGHT, id).apply()
}
