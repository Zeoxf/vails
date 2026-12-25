package com.vails.contract

import android.content.Context
import android.net.Uri
import android.os.Environment
import androidx.core.content.FileProvider
import java.io.File

/**
 * Lokasi berkas aplikasi + akses FileProvider yang tervalidasi.
 * Setiap root di [shareRoots] HARUS cocok dengan entri di res/xml/file_paths.xml.
 */
object VailsFiles {
    fun authority(context: Context) = "${context.packageName}.fileprovider"

    /** cache-path "plugin_cache" (plugins/) */
    fun cachePluginsDir(context: Context) = File(context.cacheDir, "plugins")

    /** cache-path "shared" (shared/) */
    fun cacheSharedDir(context: Context) = File(context.cacheDir, "shared")

    /** files-path "packs" (packs/) — hasil impor paket ZIP */
    fun packsDir(context: Context) = File(context.filesDir, "packs")

    /** external-files-path "exports" (Export/), fallback files-path "export" (export/) */
    fun exportDir(context: Context): File =
        context.getExternalFilesDir("Export") ?: File(context.filesDir, "export")

    /** external-files-path "downloads" (Download/), fallback tidak dibagikan */
    fun downloadsDir(context: Context): File =
        context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: File(context.filesDir, "downloads")

    /** Indeks pustaka & catatan (media_index.json, notes.json). Privat, tidak dibagikan via FileProvider. */
    fun libraryDir(context: Context) = File(context.filesDir, "library")

    /** files-path "converted" (library/converted/) — hasil Converter & impor. Hanya subfolder ini yang dibagikan. */
    fun convertedDir(context: Context) = File(libraryDir(context), "converted")

    /** Folder bersama Termux Bridge (inbox/ & outbox/). Tidak dibagikan via FileProvider. */
    fun bridgeDir(context: Context): File =
        context.getExternalFilesDir("bridge") ?: File(context.filesDir, "bridge")

    fun ensureDirs(context: Context) {
        listOf(
            cachePluginsDir(context), cacheSharedDir(context), packsDir(context),
            exportDir(context), downloadsDir(context), libraryDir(context),
        ).forEach { it.mkdirs() }
    }

    fun shareRoots(context: Context): List<File> = listOf(
        cachePluginsDir(context),
        cacheSharedDir(context),
        packsDir(context),
        File(context.filesDir, "export"),
        convertedDir(context),
        context.getExternalFilesDir("Export"),
        context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),
    ).filterNotNull()

    /**
     * content:// URI untuk dibagikan ke plugin/aplikasi lain.
     * @throws IllegalArgumentException bila [file] di luar folder yang diizinkan.
     */
    fun uriFor(context: Context, file: File): Uri {
        require(SecurityUtils.isInsideAny(shareRoots(context), file)) {
            "Berkas di luar folder yang boleh dibagikan: ${file.name}"
        }
        return FileProvider.getUriForFile(context, authority(context), file)
    }
}
