package com.vails.core.theme

import android.content.Context
import android.net.Uri
import com.vails.contract.SecurityUtils
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipFile

/**
 * Impor theme pack dari .zip atau .md tunggal. Aturan keamanan:
 *  - ZIP: seluruh entri divalidasi dulu (Zip Slip lewat [SecurityUtils.safeResolve]; batas jumlah entri & total byte),
 *    hanya ekstensi di [ThemePaths.ALLOWED_EXT] (font/gambar/teks) — pack berisi tipe lain ditolak utuh;
 *  - diekstrak ke folder sementara di cacheDir, divalidasi, baru disalin ke filesDir/themes/<id>;
 *  - SHA-256 opsional (bila diberikan HARUS cocok);
 *  - tema tidak bisa menimpa ID tema bawaan.
 * Jalankan di thread latar (I/O).
 */
object ThemeImporter {
    private const val MAX_ENTRIES = 200
    private const val MAX_EXTRACT_BYTES = 32L * 1024 * 1024
    private const val MAX_IMPORT_BYTES = 32L * 1024 * 1024

    fun fromUri(context: Context, registry: ThemeRegistry, uri: Uri, expectedSha256: String? = null): ThemeRegistry.InstallResult {
        val staged = File(context.cacheDir, "theme_import_${System.nanoTime()}.tmp")
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: return ThemeRegistry.InstallResult.Error("Berkas tidak bisa dibuka")
            input.use { ins ->
                FileOutputStream(staged).use { out ->
                    val buf = ByteArray(16 * 1024)
                    var total = 0L
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_IMPORT_BYTES) return ThemeRegistry.InstallResult.Error("Berkas terlalu besar (> 32 MB)")
                        out.write(buf, 0, n)
                    }
                }
            }
            val isZip = staged.inputStream().use { it.read() == 0x50 && it.read() == 0x4B }
            return if (isZip) {
                installZip(context, registry, staged, expectedSha256)
            } else {
                if (staged.length() > ThemeMdParser.MAX_BYTES) {
                    ThemeRegistry.InstallResult.Error("theme.md terlalu besar (> ${ThemeMdParser.MAX_BYTES / 1024} KB)")
                } else {
                    registry.installMd(staged.readText())
                }
            }
        } catch (e: Exception) {
            return ThemeRegistry.InstallResult.Error("Impor gagal: ${e.message}")
        } finally {
            staged.delete()
        }
    }

    fun installZip(
        context: Context,
        registry: ThemeRegistry,
        zip: File,
        expectedSha256: String? = null,
    ): ThemeRegistry.InstallResult {
        if (!expectedSha256.isNullOrBlank() && !SecurityUtils.verifySha256(zip, expectedSha256)) {
            return ThemeRegistry.InstallResult.Error("SHA-256 tidak cocok — pack ditolak")
        }
        val tmp = File(context.cacheDir, "theme_tmp_${System.nanoTime()}")
        try {
            // 1) pra-pemeriksaan tipe berkas
            ZipFile(zip).use { zf ->
                var n = 0
                val en = zf.entries()
                while (en.hasMoreElements()) {
                    val e = en.nextElement()
                    if (++n > MAX_ENTRIES) return ThemeRegistry.InstallResult.Error("Terlalu banyak entri (> $MAX_ENTRIES)")
                    if (e.isDirectory) continue
                    if (ThemePaths.extensionOf(e.name) !in ThemePaths.ALLOWED_EXT) {
                        return ThemeRegistry.InstallResult.Error("Tipe berkas tidak diizinkan di theme pack: ${e.name}")
                    }
                }
            }
            // 2) ekstraksi aman (Zip Slip, batas total)
            SecurityUtils.extractZipSafely(zip, tmp, MAX_ENTRIES, MAX_EXTRACT_BYTES)

            return installExtracted(registry, tmp)
        } catch (e: SecurityException) {
            return ThemeRegistry.InstallResult.Error("Pack ditolak (path berbahaya): ${e.message}")
        } catch (e: IOException) {
            return ThemeRegistry.InstallResult.Error("Pack rusak/terlalu besar: ${e.message}")
        } catch (e: Exception) {
            return ThemeRegistry.InstallResult.Error("Pack tidak valid: ${e.message}")
        } finally {
            tmp.deleteRecursively()
        }
    }

    /** Pasang pack yang sudah terekstrak (mis. packs/<id>) dengan aturan yang sama seperti impor ZIP. */
    fun installDir(
        registry: ThemeRegistry,
        dir: File,
        canReplace: (String) -> Boolean = { true },
    ): ThemeRegistry.InstallResult {
        val files = dir.walkTopDown().filter { it.isFile }.take(MAX_ENTRIES + 1).toList()
        if (files.size > MAX_ENTRIES) return ThemeRegistry.InstallResult.Error("Terlalu banyak entri (> $MAX_ENTRIES)")
        files.firstOrNull { ThemePaths.extensionOf(it.name) !in ThemePaths.ALLOWED_EXT }?.let {
            return ThemeRegistry.InstallResult.Error("Tipe berkas tidak diizinkan di theme pack: ${it.name}")
        }
        if (files.sumOf { it.length() } > MAX_EXTRACT_BYTES) return ThemeRegistry.InstallResult.Error("Pack terlalu besar")
        return try {
            installExtracted(registry, dir, canReplace)
        } catch (e: Exception) {
            ThemeRegistry.InstallResult.Error("Pack tidak valid: ${e.message}")
        }
    }

    private fun installExtracted(
        registry: ThemeRegistry,
        tmp: File,
        canReplace: (String) -> Boolean = { true },
    ): ThemeRegistry.InstallResult {
            // 3) cari root pack
            val root = when {
                File(tmp, ThemePaths.THEME_FILE).isFile -> tmp
                else -> tmp.listFiles()
                    ?.filter { it.isDirectory && File(it, ThemePaths.THEME_FILE).isFile }
                    ?.singleOrNull()
            } ?: return ThemeRegistry.InstallResult.Error("theme.md tidak ditemukan di root pack")

            // 4) batas ukuran per berkas
            val tooBig = root.walkTopDown().firstOrNull { f ->
                f.isFile && when (ThemePaths.extensionOf(f.name)) {
                    in ThemePaths.FONT_EXT -> f.length() > ThemePaths.MAX_FONT_BYTES
                    in ThemePaths.IMAGE_EXT -> f.length() > ThemePaths.MAX_IMAGE_BYTES
                    else -> f.length() > ThemeMdParser.MAX_BYTES
                }
            }
            if (tooBig != null) return ThemeRegistry.InstallResult.Error("Berkas terlalu besar: ${tooBig.name}")

            // 5) parse + cek aset
            val themeFile = File(root, ThemePaths.THEME_FILE)
            val parsed = ThemeMdParser.parse(themeFile.readText())
            if (parsed is ThemeMdParser.Result.Error) return ThemeRegistry.InstallResult.Error(parsed.reason)
            val ok = parsed as ThemeMdParser.Result.Ok

            val warnings = ArrayList(ok.warnings)
            ok.spec.surfaces.domeImage?.let { rel ->
                if (ThemePaths.resolveAsset(root, rel, ThemePaths.IMAGE_EXT, ThemePaths.MAX_IMAGE_BYTES) == null) {
                    warnings += "domeImage \"$rel\" tidak ditemukan/tidak valid — diabaikan"
                }
            }
            val f = ok.spec.fonts
            listOf("signature" to f.signature, "display" to f.display, "body" to f.body, "mono" to f.mono).forEach { (slot, ref) ->
                ref.file?.let { rel ->
                    if (ThemePaths.resolveAsset(root, rel, ThemePaths.FONT_EXT, ThemePaths.MAX_FONT_BYTES) == null) {
                        warnings += "font $slot \"$rel\" tidak ditemukan/tidak valid — pakai fallback sistem"
                    }
                }
            }
            if (File(registry.themesDir, ok.spec.id).exists() && !canReplace(ok.spec.id)) {
                return ThemeRegistry.InstallResult.Error("ID tema \"${ok.spec.id}\" sudah dipakai")
            }
            return registry.installFromDir(root, ok.spec, warnings)
    }
}
