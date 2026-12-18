package com.vails.core.downloader

import com.vails.core.VailsConfig
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class DownloadCanceledException : IOException("Dibatalkan")

/** HTTP minimal berbasis HttpURLConnection. Hanya HTTPS. */
object HttpFetcher {
    private const val BUF = 16 * 1024

    fun download(
        url: String,
        target: File,
        onProgress: (downloaded: Long, total: Long) -> Unit = { _, _ -> },
        isCanceled: () -> Boolean = { false },
    ) {
        val conn = open(url)
        try {
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) throw IOException("HTTP $code")
            val total = conn.contentLengthLong
            target.parentFile?.mkdirs()
            conn.inputStream.use { input ->
                FileOutputStream(target).use { out ->
                    val buf = ByteArray(BUF)
                    var done = 0L
                    while (true) {
                        if (isCanceled()) throw DownloadCanceledException()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        onProgress(done, total)
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    fun fetchText(url: String, maxBytes: Int = 1 shl 20): String {
        val conn = open(url)
        try {
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) throw IOException("HTTP $code")
            conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(BUF)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > maxBytes) throw IOException("Respons terlalu besar")
                }
                return String(out.toByteArray(), Charsets.UTF_8)
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun open(url: String): HttpURLConnection {
        val u = URL(url)
        require(u.protocol == "https") { "Hanya HTTPS yang diizinkan" }
        return (u.openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", VailsConfig.USER_AGENT)
        }
    }
}
