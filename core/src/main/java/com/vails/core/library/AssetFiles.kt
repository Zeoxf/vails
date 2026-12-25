package com.vails.core.library

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import com.vails.contract.SecurityUtils
import com.vails.contract.VailsFiles
import com.vails.core.downloader.engine.QueueStore
import java.io.File

/** Operasi berkas aset: ganti nama (ekstensi dijaga) dan hapus permanen. */
object AssetFiles {
    private const val FORBIDDEN = "/\\:*?\"<>|"

    /** null = nama sah. */
    fun problemWith(base: String): String? = when {
        base.isBlank() -> "Nama tidak boleh kosong"
        base.length > 120 -> "Maksimal 120 karakter"
        base.startsWith(".") -> "Nama tidak boleh diawali titik"
        base.any { it in FORBIDDEN || it.code < 32 } -> "Karakter $FORBIDDEN tidak boleh dipakai"
        else -> null
    }

    /** Nama berkas saat ini (dengan ekstensi), null bila tidak terbaca. */
    fun currentName(context: Context, uri: String): String? {
        val u = Uri.parse(uri)
        localFile(context, u)?.let { return it.name }
        return try {
            context.contentResolver.query(u, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        } catch (e: Exception) {
            null
        }
    }

    /** Ganti nama berkas lalu selaraskan sidecar dan entri antrean. Catatan tetap tertaut (id aset tetap). */
    fun rename(context: Context, store: QueueStore, assetId: String, base: String): String? {
        problemWith(base)?.let { return it }
        val record = Library.index.record(assetId) ?: return "Aset tidak ditemukan"
        val old = currentName(context, record.asset.uri) ?: return "Berkas tidak ditemukan"
        val ext = old.substringAfterLast('.', "")
        val typedExt = ext.isNotEmpty() && base.endsWith(".$ext", ignoreCase = true)
        val stem = if (typedExt) base.dropLast(ext.length + 1) else base
        problemWith(stem)?.let { return it }
        val name = if (ext.isEmpty()) stem else "$stem.$ext"
        var newUri = record.asset.uri
        var newName = name
        if (name != old) {
            val u = Uri.parse(record.asset.uri)
            val file = localFile(context, u)
            if (file != null) {
                val dest = File(file.parentFile, name)
                if (dest.exists()) return "Nama itu sudah dipakai"
                if (!file.renameTo(dest)) return "Gagal mengganti nama"
                newUri = if (u.scheme == "file") Uri.fromFile(dest).toString() else VailsFiles.uriFor(context, dest).toString()
            } else {
                try {
                    val values = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name) }
                    if (context.contentResolver.update(u, values, null, null) < 1) return "Gagal mengganti nama"
                } catch (e: Exception) {
                    return "Sistem menolak penggantian nama berkas ini"
                }
                newName = currentName(context, record.asset.uri) ?: name
            }
        }
        Library.index.put(record.copy(asset = record.asset.copy(uri = newUri, title = stem)))
        if (assetId.startsWith("dl-")) {
            store.update(assetId.removePrefix("dl-")) { it.copy(outputName = newName, outputUri = newUri) }
        }
        return null
    }

    /** true bila berkas sudah tidak ada (terhapus sekarang atau sebelumnya). */
    fun delete(context: Context, uri: String): Boolean {
        val u = Uri.parse(uri)
        localFile(context, u)?.let { return !it.exists() || it.delete() }
        return try {
            context.contentResolver.delete(u, null, null) > 0 || currentName(context, uri) == null
        } catch (e: Exception) {
            false
        }
    }

    /** Berkas lokal untuk file:// atau URI FileProvider milik aplikasi; null untuk MediaStore. */
    private fun localFile(context: Context, u: Uri): File? {
        if (u.scheme == "file") return u.path?.let { File(it) }
        if (u.authority != VailsFiles.authority(context)) return null
        val parts = u.pathSegments
        if (parts.size < 2) return null
        val root = when (parts[0]) {
            "downloads" -> context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            "exports" -> context.getExternalFilesDir("Export")
            "converted" -> VailsFiles.convertedDir(context)
            else -> null
        } ?: return null
        val file = File(root, parts.drop(1).joinToString("/"))
        return file.takeIf { SecurityUtils.isInsideAny(listOf(root), it) }
    }
}
