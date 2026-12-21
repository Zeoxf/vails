package com.vails.core.downloader.provider

import com.vails.core.downloader.CancelToken
import com.vails.core.downloader.DownloadEntry
import com.vails.core.downloader.DownloadLimits
import com.vails.core.downloader.DownloadTarget
import com.vails.core.downloader.UrlClassifier
import com.vails.core.downloader.UrlKind
import com.vails.core.downloader.UrlRules
import com.vails.core.downloader.engine.FetchContext
import com.vails.core.downloader.engine.FetchOutcome
import com.vails.core.downloader.exec.HttpTransport
import org.json.JSONException
import org.json.JSONObject
import java.net.URI

/**
 * Adapter API berbasis baseUrl (Settings → Downloader) yang kompatibel dengan respons gaya Cobalt:
 *   POST <baseUrl>  {"url": "...", "videoQuality": "1080", "downloadMode": "auto|audio", "filenameStyle": "basic"}
 *   → {"status":"tunnel|redirect","url":"https://…","filename":"…"} | {"status":"picker","picker":[{"url":…}]}
 *     | {"status":"error","error":{"code":"error.api.…"}}  (alias lama: "stream", "rate-limit", "text")
 * Tanpa endpoint (kosong/tidak valid) provider ini "belum siap" dan dilewati dengan alasan jelas — tidak pernah crash.
 * Hanya https; redirect pada POST tidak diikuti; kunci API hanya dikirim ke baseUrl.
 */
class ConfigurableApiProvider(
    private val transport: HttpTransport,
    private val settings: () -> ProviderSettings,
    private val maxBytes: Long = DownloadLimits.MAX_BYTES,
) : DownloadProvider {

    override val id = ID
    override val label = "API (Cobalt-style)"

    override fun availability(): Availability {
        val s = settings()
        if (s.apiBaseUrl.isBlank()) return Availability.NotReady("endpoint API belum diatur (Settings → Downloader)")
        s.apiBaseUrlError()?.let { return Availability.NotReady("endpoint API tidak valid: $it") }
        return Availability.Ready
    }

    override fun cannotHandleReason(url: String, options: ProviderOptions): String? {
        (availability() as? Availability.NotReady)?.let { return it.reason }
        if (options.target == DownloadTarget.ARCHIVE || options.target == DownloadTarget.PLUGIN) return "hanya untuk tautan media"
        if (UrlRules.hasDirectFileExtension(url)) return "tautan berkas langsung ditangani HTTP langsung"
        if (UrlClassifier.classify(url) is UrlKind.DirectOrGitHub) return "tautan GitHub/berkas ditangani resolver langsung"
        val apiHost = hostOf(settings().apiBaseUrl)
        if (apiHost != null && apiHost == hostOf(url)) return "tautan menunjuk ke endpoint API itu sendiri"
        return null
    }

    override fun resolve(url: String, options: ProviderOptions, token: CancelToken): ResolveResult {
        (availability() as? Availability.NotReady)?.let { return ResolveResult.Unsupported(it.reason) }
        val s = settings()
        val body = JSONObject()
            .put("url", UrlRules.withoutFragment(url))
            .put("videoQuality", options.videoQuality)
            .put("downloadMode", if (options.audioOnly) "audio" else "auto")
            .put("filenameStyle", "basic")
            .toString()
            .toByteArray(Charsets.UTF_8)
        val headers = LinkedHashMap<String, String>()
        headers["Accept"] = "application/json"
        headers["Content-Type"] = "application/json"
        authHeader(s.apiKey)?.let { headers["Authorization"] = it }

        return when (val r = transport.request("POST", s.apiBaseUrl.trim(), body, headers, MAX_RESPONSE_BYTES, token)) {
            is HttpTransport.HttpResponse.Ok -> parseResponse(r.code, r.body, r.location, r.retryAfterMs)
            is HttpTransport.HttpResponse.Retry -> ResolveResult.Failed("API: ${r.message}", true, r.retryAfterMs)
            is HttpTransport.HttpResponse.Fatal -> ResolveResult.Failed("API: ${r.message}", false)
            HttpTransport.HttpResponse.Interrupted -> ResolveResult.Interrupted
        }
    }

    override fun download(entry: DownloadEntry, resolved: ResolveResult.Resolved, ctx: FetchContext): FetchOutcome =
        fetchToPart(transport, resolved.url, ctx, maxBytes, rejectHtml = true, nameOverride = resolved.fileName, mimeOverride = resolved.mimeHint,
            extraHeaders = mapOf("User-Agent" to HttpTransport.BROWSER_UA))

    /** Uji endpoint (tombol "Tes endpoint"): GET baseUrl; instance Cobalt menjawab JSON berisi objek "cobalt". */
    fun probe(token: CancelToken): ProbeResult {
        (availability() as? Availability.NotReady)?.let { return ProbeResult(false, "Belum siap: ${it.reason}") }
        val s = settings()
        val headers = linkedMapOf("Accept" to "application/json")
        authHeader(s.apiKey)?.let { headers["Authorization"] = it }
        return when (val r = transport.request("GET", s.apiBaseUrl.trim(), null, headers, MAX_RESPONSE_BYTES, token)) {
            is HttpTransport.HttpResponse.Ok -> probeResult(r.code, r.body, r.location)
            is HttpTransport.HttpResponse.Retry -> ProbeResult(false, "Tidak terjangkau: ${r.message}")
            is HttpTransport.HttpResponse.Fatal -> ProbeResult(false, "Gagal: ${r.message}")
            HttpTransport.HttpResponse.Interrupted -> ProbeResult(false, "Dibatalkan")
        }
    }

    data class ProbeResult(val ok: Boolean, val message: String)

    companion object {
        const val ID = "configurable-api"
        const val MAX_RESPONSE_BYTES = 256 * 1024

        private fun hostOf(url: String): String? = try {
            URI(UrlRules.withoutFragment(url.trim())).host?.lowercase()
        } catch (e: Exception) {
            null
        }

        /** "Api-Key <kunci>" (Cobalt); kunci yang sudah berawalan skema (Bearer …) dipakai apa adanya. */
        fun authHeader(key: String): String? {
            val k = key.trim()
            if (k.isEmpty()) return null
            if (k.startsWith("Bearer ", true) || k.startsWith("Api-Key ", true)) return k
            return "Api-Key $k"
        }

        fun probeResult(code: Int, body: ByteArray, location: String?): ProbeResult {
            if (code in 300..399) return ProbeResult(false, "Endpoint mengalihkan ke ${location ?: "?"} — perbarui baseUrl")
            if (code == 401 || code == 403) return ProbeResult(false, "Server menolak (HTTP $code) — API key kosong atau salah")
            if (code == 404) return ProbeResult(false, "HTTP 404 — baseUrl bukan endpoint API")
            if (code >= 500) return ProbeResult(false, "Server API bermasalah (HTTP $code)")
            val json = try { JSONObject(String(body, Charsets.UTF_8)) } catch (e: JSONException) {
                return ProbeResult(false, "HTTP $code tetapi respons bukan JSON — baseUrl mungkin halaman web, bukan API")
            }
            val info = json.optJSONObject("cobalt")
                ?: return ProbeResult(true, "Terhubung (HTTP $code), tetapi bukan format info Cobalt; tetap dicoba saat mengunduh")
            val version = info.optString("version", "?")
            val services = info.optJSONArray("services")?.length()
            return ProbeResult(true, "Cobalt v$version" + (services?.let { " · $it layanan" } ?: "") + " siap")
        }

        /**
         * Murni (tanpa jaringan) agar mudah diuji. Menerjemahkan respons API menjadi [ResolveResult] dengan
         * alasan yang bisa dibaca pengguna. Platform/konten yang tidak didukung = [ResolveResult.Unsupported]
         * (provider lain boleh mencoba); masalah kunci/limit/server = [ResolveResult.Failed].
         */
        fun parseResponse(code: Int, body: ByteArray, location: String? = null, retryAfterMs: Long? = null): ResolveResult {
            if (code in 300..399) {
                return ResolveResult.Failed("API mengalihkan permintaan ke ${location ?: "alamat lain"} — perbarui baseUrl di Settings", false)
            }
            val json = try {
                JSONObject(String(body, Charsets.UTF_8))
            } catch (e: JSONException) {
                return when {
                    code == 401 || code == 403 -> authFailed(code)
                    code == 404 -> ResolveResult.Failed("Endpoint API tidak ditemukan (HTTP 404) — pastikan baseUrl menunjuk ke API, bukan halaman web", false)
                    code == 429 -> ResolveResult.Failed("Server API membatasi permintaan (HTTP 429)", true, retryAfterMs)
                    code >= 500 -> ResolveResult.Failed("Server API bermasalah (HTTP $code)", true, retryAfterMs)
                    else -> ResolveResult.Failed("Respons API bukan JSON (HTTP $code) — baseUrl mungkin bukan endpoint API", false)
                }
            }
            val status = json.optString("status", "")
            val errorCode = json.optJSONObject("error")?.optString("code", "")?.ifEmpty { null }

            return when (status) {
                "tunnel", "redirect", "stream", "success" -> {
                    val url = json.optString("url", "").trim()
                    val bad = UrlRules.validate(url)
                    if (url.isEmpty()) ResolveResult.Failed("API sukses tetapi tidak mengembalikan URL", false)
                    else if (bad != null) ResolveResult.Failed("URL dari API ditolak: $bad", false)
                    else ResolveResult.Resolved(url, json.optString("filename", "").ifEmpty { null })
                }
                "picker" -> pickFrom(json)
                "local-processing" ->
                    ResolveResult.Unsupported("server meminta pemrosesan lokal (penggabungan di perangkat) yang belum didukung")
                "rate-limit" -> ResolveResult.Failed(json.optString("text", "").ifEmpty { "Server API membatasi permintaan" }, true, retryAfterMs)
                "error" -> mapError(errorCode ?: json.optString("text", ""), retryAfterMs)
                else -> when {
                    code == 401 || code == 403 -> authFailed(code)
                    code == 429 -> ResolveResult.Failed("Server API membatasi permintaan (HTTP 429)", true, retryAfterMs)
                    code >= 500 -> ResolveResult.Failed("Server API bermasalah (HTTP $code)", true, retryAfterMs)
                    errorCode != null -> mapError(errorCode, retryAfterMs)
                    else -> ResolveResult.Failed("Respons API tidak dikenali (status \"${status.take(40)}\", HTTP $code)", false)
                }
            }
        }

        private fun authFailed(code: Int) =
            ResolveResult.Failed("Server API menolak (HTTP $code): API key kosong atau salah — isi di Settings → Downloader", false)

        private fun pickFrom(json: JSONObject): ResolveResult {
            val arr = json.optJSONArray("picker")
            var chosen: JSONObject? = null
            var count = 0
            if (arr != null) {
                count = arr.length()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    if (o.optString("type") == "video") { chosen = o; break }
                    if (chosen == null) chosen = o
                }
            }
            val url = chosen?.optString("url", "")?.trim().orEmpty().ifEmpty { json.optString("audio", "").trim() }
            if (url.isEmpty()) return ResolveResult.Unsupported("API mengembalikan pilihan (picker) kosong")
            UrlRules.validate(url)?.let { return ResolveResult.Failed("URL dari API ditolak: $it", false) }
            return ResolveResult.Resolved(url, note = if (count > 1) "picker: mengambil 1 dari $count item" else null)
        }

        internal fun mapError(raw: String, retryAfterMs: Long?): ResolveResult {
            val c = raw.trim()
            fun unsupported(msg: String) = ResolveResult.Unsupported(msg)
            return when {
                c.isEmpty() -> ResolveResult.Failed("Server API menolak permintaan tanpa alasan", false)
                c.contains("link.unsupported") || c.contains("service.unsupported") ->
                    unsupported("platform/tautan ini tidak didukung oleh server API")
                c.contains("link.invalid") || c.contains("link.missing") -> unsupported("server API menganggap tautan tidak valid")
                c.contains("content.video.age") -> unsupported("konten dibatasi usia")
                c.contains("content.video.private") || c.contains("content.video.unavailable") || c.contains("content.post.private") ||
                    c.contains("content.post.unavailable") -> unsupported("konten privat, dihapus, atau dibatasi wilayah")
                c.contains("content.video.live") -> unsupported("siaran langsung tidak didukung")
                c.contains("content.too_long") -> unsupported("durasi konten melebihi batas server API")
                c.contains("content.no_matching_format") -> unsupported("tidak ada format yang cocok dengan pengaturan kualitas")
                c.contains("auth.") -> ResolveResult.Failed("Server API membutuhkan API key yang valid ($c) — isi di Settings → Downloader", false)
                c.contains("rate_exceeded") -> ResolveResult.Failed("Server API membatasi permintaan (rate limit)", true, retryAfterMs)
                c.contains("service.unavailable") || c.contains("fetch.fail") || c.contains("fetch.critical") ||
                    c.contains("fetch.empty") || c.contains("fetch.short_link") ->
                    ResolveResult.Failed("Server API gagal mengambil konten ($c)", true, retryAfterMs)
                else -> ResolveResult.Failed("Server API menolak: ${c.take(120)}", false)
            }
        }
    }
}
