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
)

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
