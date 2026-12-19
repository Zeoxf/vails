package com.vails.core.downloader

import java.net.URI
import java.net.URISyntaxException

enum class DownloadStatus(val label: String) {
    QUEUED("Antre"),
    RUNNING("Berjalan"),
    DONE("Selesai"),
    FAILED("Gagal"),
    CANCELED("Dibatalkan");

    companion object {
        /** Nilai tak dikenal -> CANCELED (aman: tidak memicu unduhan otomatis). */
        fun fromName(name: String?): DownloadStatus = values().firstOrNull { it.name == name } ?: CANCELED
    }
}

data class DownloadEntry(
    val id: String,
    val url: String,
    val fileName: String,
    val sha256: String?,
    val status: DownloadStatus,
    val createdAt: Long,
    /** Preferensi pengguna (dicatat saja; pengunduh nyata menyusul). null = tidak diset. */
    val format: String? = null,
    val quality: String? = null,
)

/** Pilihan chip Format/Kualitas. Logika murni (tanpa UI) agar bisa diuji. */
object DownloadOptions {
    const val AUTO = "Auto"
    val FORMATS = listOf(AUTO, "MP4", "MP3", "Gambar")

    fun qualitiesFor(format: String?): List<String> = when (format) {
        "MP4" -> listOf("Terbaik", "1080p", "720p", "480p")
        "MP3" -> listOf("Terbaik", "320k", "192k", "128k")
        else -> listOf("Asli")
    }

    fun sanitizeFormat(format: String?): String? = format?.takeIf { it in FORMATS }

    fun sanitizeQuality(format: String?, quality: String?): String? =
        quality?.takeIf { it in qualitiesFor(format) }
}

object UrlRules {
    const val MAX_URL_LENGTH = 2048
    private val UNSAFE = Regex("[^A-Za-z0-9._-]")

    /** null = valid; selain itu pesan kesalahan. Hanya https, tanpa userinfo. */
    fun validate(raw: String): String? {
        val url = raw.trim()
        if (url.isEmpty()) return "URL kosong"
        if (url.length > MAX_URL_LENGTH) return "URL terlalu panjang"
        if (url.any { it.isWhitespace() || it.isISOControl() }) return "URL tidak boleh berisi spasi/karakter kontrol"
        val uri = try {
            URI(url)
        } catch (e: URISyntaxException) {
            return "Format URL tidak valid"
        }
        if (uri.scheme?.lowercase() != "https") return "Hanya URL https:// yang didukung"
        if (uri.host.isNullOrBlank()) return "URL tidak punya host"
        if (uri.userInfo != null) return "URL dengan user:password tidak diizinkan"
        return null
    }

    fun fileNameFor(url: String): String {
        val path = try {
            URI(url.trim()).path.orEmpty()
        } catch (e: URISyntaxException) {
            ""
        }
        val cleaned = path.substringAfterLast('/').replace(UNSAFE, "_").trimStart('.').take(100)
        return cleaned.ifEmpty { "download.bin" }
    }
}
