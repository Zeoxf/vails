package com.vails.core.downloader.exec

import com.vails.core.downloader.CancelToken
import com.vails.core.downloader.ProgressSink
import com.vails.core.downloader.UrlRules
import com.vails.core.downloader.registry.HostPolicy
import java.io.ByteArrayOutputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

/**
 * Transport HTTPS murni (HttpURLConnection, tanpa dependensi). Aturan keras:
 *  - hanya https; setiap lompatan redirect divalidasi ulang (tidak ada downgrade ke http), maks 5 lompatan
 *  - Accept-Encoding: identity (Range & Content-Length tetap bermakna)
 *  - resume dengan Range + If-Range (validator disimpan di sidecar .meta); 200 = mulai ulang dari nol
 *  - batas ukuran, deteksi koneksi terputus (Content-Length tidak terpenuhi) -> Retry
 */
class HttpTransport(
    private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
    private val resolver: HostPolicy.Resolver = HostPolicy.SYSTEM,
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 30_000,
    private val progressIntervalMs: Long = 300L,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    sealed class Result {
        data class Ok(val bytes: Long, val total: Long, val contentType: String?, val fileName: String?) : Result()
        data class Retry(val message: String, val retryAfterMs: Long? = null) : Result()
        data class Fatal(val message: String) : Result()
        object Interrupted : Result()
    }

    sealed class BytesResult {
        data class Ok(val bytes: ByteArray, val contentType: String?) : BytesResult()
        data class Retry(val message: String, val retryAfterMs: Long? = null) : BytesResult()
        data class Fatal(val message: String) : BytesResult()
        object Interrupted : BytesResult()
    }

    sealed class HttpResponse {
        /** Respons lengkap apa pun kode HTTP-nya (termasuk 4xx/5xx dengan badan JSON). Redirect TIDAK diikuti. */
        class Ok(
            val code: Int, val body: ByteArray, val contentType: String?, val location: String?, val retryAfterMs: Long?,
            /** Nilai `Set-Cookie` (hanya pasangan nama=nilai) — dipakai resolver TikTok agar CDN menerima unduhan. */
            val cookies: List<String> = emptyList(),
            /** Validator cache (registry Raw: If-None-Match / 304). */
            val etag: String? = null,
            val lastModified: String? = null,
        ) : HttpResponse()
        data class Retry(val message: String, val retryAfterMs: Long? = null) : HttpResponse()
        data class Fatal(val message: String) : HttpResponse()
        object Interrupted : HttpResponse()
    }

    private class Opened(val conn: HttpURLConnection, val code: Int, val finalUrl: String)

    private class Abort(val retry: Boolean, val msg: String, val retryAfterMs: Long? = null) : Exception(msg)

    // ------------------------------------------------------------------ unduh ke .part

    fun download(
        url: String,
        part: PartFile,
        token: CancelToken,
        progress: ProgressSink,
        maxBytes: Long,
        rejectHtml: Boolean,
        extraHeaders: Map<String, String> = emptyMap(),
    ): Result {
        var allowResume = true
        while (true) {
            val offset = if (allowResume) part.length() else 0L
            if (!allowResume) part.delete()
            var conn: HttpURLConnection? = null
            try {
                val opened = openFollowing(url, offset, if (offset > 0) part.readValidator() else null, extraHeaders)
                conn = opened.conn
                val code = opened.code
                var append = false
                var total = -1L
                when (code) {
                    200 -> {
                        val len = conn.contentLengthLong
                        total = if (len >= 0) len else -1L
                    }
                    206 -> {
                        val range = parseContentRange(conn.getHeaderField("Content-Range"))
                        if (range == null || range.first != offset || offset == 0L) {
                            // Server menyambung dari posisi lain: mulai ulang tanpa Range.
                            allowResume = false
                            conn.disconnect()
                            continue
                        }
                        append = true
                        total = range.third ?: (conn.contentLengthLong.takeIf { it >= 0 }?.plus(offset) ?: -1L)
                    }
                    416 -> {
                        allowResume = false
                        conn.disconnect()
                        continue
                    }
                    else -> {
                        val a = failureFor(code, conn)
                        return if (a.retry) Result.Retry(a.msg, a.retryAfterMs) else Result.Fatal(a.msg)
                    }
                }
                val contentType = conn.contentType
                if (rejectHtml && isHtml(contentType)) {
                    return Result.Fatal(
                        "Server mengirim halaman web (HTML), bukan berkas. Untuk tautan halaman media, aktifkan Termux Bridge."
                    )
                }
                if (total > maxBytes) return Result.Fatal("Ukuran berkas melebihi batas (${maxBytes / (1024 * 1024)} MB)")
                if (!append) part.delete()
                part.writeValidator(validatorOf(conn))
                val fileName = UrlRules.sanitizeName(parseDisposition(conn.getHeaderField("Content-Disposition")))

                var written = if (append) offset else 0L
                var lastReport = 0L
                part.file.parentFile?.mkdirs()
                FileOutputStream(part.file, append).use { out ->
                    conn.inputStream.use { input ->
                        val buf = ByteArray(32 * 1024)
                        progress.report(written, total)
                        while (true) {
                            if (token.isCancelled) {
                                out.flush()
                                return Result.Interrupted
                            }
                            val n = input.read(buf)
                            if (n < 0) break
                            written += n
                            if (written > maxBytes) {
                                part.delete()
                                return Result.Fatal("Ukuran berkas melebihi batas (${maxBytes / (1024 * 1024)} MB)")
                            }
                            out.write(buf, 0, n)
                            val wait = SpeedCap.reserve(n)
                            if (wait > 0) token.sleep(wait) // pembatalan diperiksa di putaran berikutnya
                            val now = clock()
                            if (now - lastReport >= progressIntervalMs) {
                                lastReport = now
                                progress.report(written, total)
                            }
                        }
                        out.flush()
                    }
                }
                if (total >= 0 && written != total) {
                    return Result.Retry("Koneksi terputus ($written dari $total byte)")
                }
                progress.report(written, if (total >= 0) total else written)
                return Result.Ok(written, if (total >= 0) total else written, contentType, fileName)
            } catch (e: Abort) {
                return if (e.retry) Result.Retry(e.msg, e.retryAfterMs) else Result.Fatal(e.msg)
            } catch (e: SSLHandshakeException) {
                return Result.Fatal("Sambungan TLS ditolak: ${e.message}")
            } catch (e: SSLPeerUnverifiedException) {
                return Result.Fatal("Sertifikat server tidak tepercaya")
            } catch (e: SSLException) {
                return Result.Retry("Gangguan TLS: ${e.message}")
            } catch (e: SocketTimeoutException) {
                return Result.Retry("Waktu habis")
            } catch (e: UnknownHostException) {
                return Result.Retry("Server tidak ditemukan / tidak ada jaringan")
            } catch (e: SocketException) {
                return Result.Retry("Koneksi terputus: ${e.message}")
            } catch (e: IOException) {
                return Result.Retry("Kesalahan I/O: ${e.message}")
            } finally {
                conn?.disconnect()
            }
        }
    }

    // ------------------------------------------------------------------ ambil byte kecil (manifest)

    fun fetchBytes(url: String, maxBytes: Int, token: CancelToken): BytesResult {
        var conn: HttpURLConnection? = null
        try {
            val opened = openFollowing(url, 0L, null)
            conn = opened.conn
            if (opened.code != 200) {
                val a = failureFor(opened.code, conn)
                return if (a.retry) BytesResult.Retry(a.msg, a.retryAfterMs) else BytesResult.Fatal(a.msg)
            }
            val declared = conn.contentLengthLong
            if (declared > maxBytes) return BytesResult.Fatal("Respons terlalu besar (> $maxBytes byte)")
            val out = ByteArrayOutputStream()
            conn.inputStream.use { input ->
                val buf = ByteArray(8 * 1024)
                while (true) {
                    if (token.isCancelled) return BytesResult.Interrupted
                    val n = input.read(buf)
                    if (n < 0) break
                    if (out.size() + n > maxBytes) return BytesResult.Fatal("Respons terlalu besar (> $maxBytes byte)")
                    out.write(buf, 0, n)
                }
            }
            return BytesResult.Ok(out.toByteArray(), conn.contentType)
        } catch (e: Abort) {
            return if (e.retry) BytesResult.Retry(e.msg, e.retryAfterMs) else BytesResult.Fatal(e.msg)
        } catch (e: SSLHandshakeException) {
            return BytesResult.Fatal("Sambungan TLS ditolak: ${e.message}")
        } catch (e: SSLPeerUnverifiedException) {
            return BytesResult.Fatal("Sertifikat server tidak tepercaya")
        } catch (e: SocketTimeoutException) {
            return BytesResult.Retry("Waktu habis")
        } catch (e: UnknownHostException) {
            return BytesResult.Retry("Server tidak ditemukan / tidak ada jaringan")
        } catch (e: IOException) {
            return BytesResult.Retry("Kesalahan I/O: ${e.message}")
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Permintaan kecil (JSON API): satu kali, tanpa mengikuti redirect (redirect pada POST ambigu & bisa membocorkan
     * kunci API). Hanya https. Badan dibatasi [maxBytes]. Kode 4xx/5xx dikembalikan apa adanya supaya pemanggil
     * bisa membaca pesan galat server.
     */
    fun request(
        method: String,
        url: String,
        body: ByteArray?,
        headers: Map<String, String>,
        maxBytes: Int,
        token: CancelToken,
    ): HttpResponse {
        UrlRules.validate(url)?.let { return HttpResponse.Fatal("URL tidak diizinkan: $it") }
        hostError(url)?.let { return HttpResponse.Fatal("URL tidak diizinkan: $it") }
        var conn: HttpURLConnection? = null
        try {
            conn = open(URL(url))
            conn.instanceFollowRedirects = false
            conn.connectTimeout = connectTimeoutMs
            conn.readTimeout = readTimeoutMs
            conn.requestMethod = method
            conn.setRequestProperty("User-Agent", USER_AGENT)
            conn.setRequestProperty("Accept-Encoding", "identity")
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            if (body != null) {
                conn.doOutput = true
                conn.setFixedLengthStreamingMode(body.size)
                conn.outputStream.use { it.write(body) }
            }
            val code = conn.responseCode
            val stream = (if (code >= 400) conn.errorStream else conn.inputStream)
            val out = ByteArrayOutputStream()
            stream?.use { input ->
                val buf = ByteArray(8 * 1024)
                while (true) {
                    if (token.isCancelled) return HttpResponse.Interrupted
                    val n = input.read(buf)
                    if (n < 0) break
                    if (out.size() + n > maxBytes) return HttpResponse.Fatal("Respons terlalu besar (> $maxBytes byte)")
                    out.write(buf, 0, n)
                }
            }
            val retryAfter = conn.getHeaderField("Retry-After")?.trim()?.toLongOrNull()?.let { (it * 1000).coerceIn(0L, MAX_RETRY_AFTER_MS) }
            val cookies = conn.headerFields.entries.filter { it.key.equals("Set-Cookie", ignoreCase = true) }
                .flatMap { it.value.orEmpty() }.map { it.substringBefore(';').trim() }.filter { '=' in it }
            return HttpResponse.Ok(code, out.toByteArray(), conn.contentType, conn.getHeaderField("Location"), retryAfter, cookies,
                conn.getHeaderField("ETag")?.trim()?.ifEmpty { null }, conn.getHeaderField("Last-Modified")?.trim()?.ifEmpty { null })
        } catch (e: SSLHandshakeException) {
            return HttpResponse.Fatal("Sambungan TLS ditolak: ${e.message}")
        } catch (e: SSLPeerUnverifiedException) {
            return HttpResponse.Fatal("Sertifikat server tidak tepercaya")
        } catch (e: SocketTimeoutException) {
            return HttpResponse.Retry("Waktu habis menghubungi server")
        } catch (e: UnknownHostException) {
            return HttpResponse.Retry("Server tidak ditemukan / tidak ada jaringan")
        } catch (e: IOException) {
            return HttpResponse.Retry("Kesalahan I/O: ${e.message}")
        } finally {
            conn?.disconnect()
        }
    }

    // ------------------------------------------------------------------ internal

    /** Buka koneksi dan ikuti redirect manual (tiap hop divalidasi https). Koneksi hasil dikembalikan terbuka. */
    private fun openFollowing(start: String, offset: Long, validator: String?, extraHeaders: Map<String, String> = emptyMap()): Opened {
        var current = start
        var hops = 0
        var headers = extraHeaders
        var origin: String? = null
        while (true) {
            UrlRules.validate(current)?.let { throw Abort(false, "URL tidak diizinkan: $it") }
            hostError(current)?.let { throw Abort(false, "URL tidak diizinkan: $it") }
            val here = originOf(current)
            // Sekali pindah host, header kredensial dibuang permanen (allowlist, bukan denylist).
            if (origin != null && origin != here) headers = headers.filterKeys { it.lowercase() in SAFE_CROSS_HOST }
            origin = here
            val conn = open(URL(current))
            conn.instanceFollowRedirects = false
            conn.connectTimeout = connectTimeoutMs
            conn.readTimeout = readTimeoutMs
            conn.requestMethod = "GET"
            conn.setRequestProperty("User-Agent", USER_AGENT)
            conn.setRequestProperty("Accept-Encoding", "identity")
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            if (offset > 0) {
                conn.setRequestProperty("Range", "bytes=$offset-")
                if (validator != null) conn.setRequestProperty("If-Range", validator)
            }
            val code = conn.responseCode
            if (code in REDIRECTS) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) throw Abort(false, "Redirect tanpa Location")
                if (++hops > MAX_REDIRECTS) throw Abort(false, "Terlalu banyak redirect (> $MAX_REDIRECTS)")
                current = try {
                    URI(current).resolve(location.trim()).toString()
                } catch (e: Exception) {
                    throw Abort(false, "Location redirect tidak valid")
                }
                continue
            }
            return Opened(conn, code, current)
        }
    }

    /** Anti-SSRF: host literal lalu hasil DNS. */
    private fun hostError(url: String): String? {
        val host = try { URL(url).host } catch (e: java.net.MalformedURLException) { return "Format URL tidak valid" }
        return HostPolicy.literalHostError(host) ?: HostPolicy.dnsError(host, resolver)
    }

    private fun originOf(url: String): String = URL(url).let { "${it.host.lowercase()}:${if (it.port < 0) it.defaultPort else it.port}" }

    private fun failureFor(code: Int, conn: HttpURLConnection): Abort {
        val retryAfter = conn.getHeaderField("Retry-After")?.trim()?.toLongOrNull()
            ?.let { (it * 1000).coerceIn(0L, MAX_RETRY_AFTER_MS) }
        return when {
            code == 408 || code == 425 || code == 429 || code in 500..599 ->
                Abort(true, "Server menjawab HTTP $code", retryAfter)
            else -> Abort(false, "Server menolak: HTTP $code")
        }
    }

    private fun validatorOf(conn: HttpURLConnection): String? {
        val etag = conn.getHeaderField("ETag")?.trim()
        if (!etag.isNullOrEmpty() && !etag.startsWith("W/")) return etag // hanya ETag kuat valid untuk If-Range
        return conn.getHeaderField("Last-Modified")?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun isHtml(contentType: String?): Boolean {
        val ct = contentType?.substringBefore(';')?.trim()?.lowercase() ?: return false
        return ct == "text/html" || ct == "application/xhtml+xml"
    }

    companion object {
        const val USER_AGENT = "Vails/1.1 (Android)"

        /** UA browser seluler (sama dengan bot WA `func/ttdl.js`): CDN TikTok/tikwm menolak UA non-browser. */
        const val BROWSER_UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Mobile Safari/537.36"
        const val MAX_REDIRECTS = 5
        private const val MAX_RETRY_AFTER_MS = 5 * 60 * 1000L
        private val REDIRECTS = setOf(301, 302, 303, 307, 308)
        private val SAFE_CROSS_HOST = setOf("user-agent", "accept", "accept-language", "accept-encoding", "referer")
        private val RANGE = Regex("^bytes\\s+(\\d+)-(\\d+)/(\\d+|\\*)$", RegexOption.IGNORE_CASE)
        private val DISP_STAR = Regex("filename\\*\\s*=\\s*[^']*'[^']*'([^;]+)", RegexOption.IGNORE_CASE)
        private val DISP_PLAIN = Regex("filename\\s*=\\s*\"?([^\";]+)\"?", RegexOption.IGNORE_CASE)

        /** (start, end, total?) dari "bytes 100-199/1000", atau null bila tidak terbaca. */
        fun parseContentRange(header: String?): Triple<Long, Long, Long?>? {
            val m = RANGE.matchEntire(header?.trim().orEmpty()) ?: return null
            val start = m.groupValues[1].toLongOrNull() ?: return null
            val end = m.groupValues[2].toLongOrNull() ?: return null
            val total = m.groupValues[3].toLongOrNull()
            return Triple(start, end, total)
        }

        /** Nama mentah dari Content-Disposition (disaring lagi oleh UrlRules.sanitizeName). */
        fun parseDisposition(header: String?): String? {
            if (header.isNullOrBlank()) return null
            DISP_STAR.find(header)?.groupValues?.get(1)?.trim()?.let { enc ->
                return try {
                    java.net.URLDecoder.decode(enc.replace("+", "%2B"), "UTF-8")
                } catch (e: Exception) {
                    enc
                }
            }
            return DISP_PLAIN.find(header)?.groupValues?.get(1)?.trim()
        }
    }
}
