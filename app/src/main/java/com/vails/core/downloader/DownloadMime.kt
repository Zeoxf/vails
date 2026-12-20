package com.vails.core.downloader

/** Pemetaan ekstensi <-> MIME sederhana (tanpa dependensi Android supaya bisa diuji di JVM). */
object DownloadMime {
    enum class Kind { IMAGE, VIDEO, AUDIO }

    private val BY_EXT: Map<String, String> = mapOf(
        "mp4" to "video/mp4", "m4v" to "video/x-m4v", "mkv" to "video/x-matroska", "webm" to "video/webm",
        "mov" to "video/quicktime", "3gp" to "video/3gpp",
        "mp3" to "audio/mpeg", "m4a" to "audio/mp4", "aac" to "audio/aac", "flac" to "audio/flac",
        "wav" to "audio/x-wav", "ogg" to "audio/ogg", "opus" to "audio/opus",
        "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "gif" to "image/gif",
        "webp" to "image/webp", "avif" to "image/avif", "heic" to "image/heic",
        "apk" to "application/vnd.android.package-archive", "zip" to "application/zip", "rar" to "application/vnd.rar", "7z" to "application/x-7z-compressed",
        "tar" to "application/x-tar", "gz" to "application/gzip", "tgz" to "application/gzip",
        "bz2" to "application/x-bzip2", "xz" to "application/x-xz",
        "pdf" to "application/pdf", "json" to "application/json", "txt" to "text/plain",
    )

    val KNOWN_EXTENSIONS: Set<String> = BY_EXT.keys

    const val OCTET = "application/octet-stream"

    fun forName(name: String?): String? {
        val ext = name?.substringAfterLast('.', "")?.lowercase().orEmpty()
        return BY_EXT[ext]
    }

    /** Pakai [hint] (Content-Type server) bila spesifik; jika tidak, tebak dari ekstensi nama berkas. */
    fun resolve(hint: String?, name: String): String {
        val h = hint?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        val generic = h.isEmpty() || h == OCTET || h == "binary/octet-stream" || h.startsWith("text/html")
        if (!generic) return h
        return forName(name) ?: OCTET
    }

    fun kindOf(mime: String?): Kind? = when {
        mime == null -> null
        mime.startsWith("image/") -> Kind.IMAGE
        mime.startsWith("video/") -> Kind.VIDEO
        mime.startsWith("audio/") -> Kind.AUDIO
        else -> null
    }
}
