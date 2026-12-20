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
 * Prioritas 2 rantai resolusi: daftar endpoint cadangan (GET + `{url}`) yang diatur pengguna, dicoba BERURUTAN.
 * Pola diadaptasi dari bot WA: banyak API publik berbeda-beda bentuk JSON-nya, jadi URL media dicari generik
 * ([MediaJsonPicker]) dan satu endpoint yang gagal tidak menghentikan rantai.
 * Shortlink TikTok (vt/vm) di-expand dulu lewat Location (tanpa mengikuti redirect otomatis).
 */
class BackupEndpointProvider(
    private val transport: HttpTransport,
    private val settings: () -> ProviderSettings,
    private val maxBytes: Long = DownloadLimits.MAX_BYTES,
) : DownloadProvider {

    override val id = ID
    override val label = "API cadangan (multi-endpoint)"

    private fun enabledSpecs(): List<EndpointSpec> = EndpointSpec.parse(settings().backupEndpoints).specs.filter { it.enabled }

    override fun availability(): Availability =
        if (enabledSpecs().isEmpty()) Availability.NotReady("daftar endpoint cadangan kosong (Settings → Downloader)") else Availability.Ready

    override fun cannotHandleReason(url: String, options: ProviderOptions): String? {
        (availability() as? Availability.NotReady)?.let { return it.reason }
        if (options.target == DownloadTarget.ARCHIVE || options.target == DownloadTarget.PLUGIN) return "hanya untuk tautan media"
        val kind = UrlClassifier.classify(url)
        if (kind is UrlKind.DirectOrGitHub) return "tautan berkas langsung/GitHub ditangani HTTP langsung"
        if (kind is UrlKind.Unsupported) return kind.reason
        if (applicable(kind).isEmpty()) return "tidak ada endpoint cadangan untuk jenis tautan ini"
        return null
    }

    private fun platformOf(kind: UrlKind): String = when (kind) {
        is UrlKind.TikTok -> "tiktok"
        is UrlKind.SocialConfigurable -> kind.platform.lowercase()
        else -> ""
    }

    private fun applicable(kind: UrlKind): List<EndpointSpec> = enabledSpecs().filter { it.appliesTo(platformOf(kind)) }

    override fun resolve(url: String, options: ProviderOptions, token: CancelToken): ResolveResult {
        val prepared = UrlClassifier.prepare(UrlRules.withoutFragment(url)) { short -> expandShortlink(short, token) }
        val kind = prepared.kind
        val specs = applicable(kind)
        if (specs.isEmpty()) return ResolveResult.Unsupported("tidak ada endpoint cadangan yang cocok")

        val problems = ArrayList<String>()
        var retryable = false
        var retryAfter: Long? = null
        for (spec in specs) {
            if (token.isCancelled) return ResolveResult.Interrupted
            var attempt = 0
            while (true) {
                when (val r = tryEndpoint(spec, prepared.url, kind, options, token)) {
                    is ResolveResult.Resolved -> return r
                    ResolveResult.Interrupted -> return ResolveResult.Interrupted
                    is ResolveResult.Unsupported -> { problems += "${spec.label()}: ${r.reason}"; break }
                    is ResolveResult.Failed -> {
                        // Batas "1 permintaan/detik" API gratis: sampai 3x coba ulang dengan jeda bertambah (1,3 s, 2,6 s, 3,9 s) seperti bot WA.
                        if (r.retryable && attempt < 3 && isRateLimit(r.message)) {
                            attempt++
                            if (token.sleep(RATE_LIMIT_PAUSE_MS * attempt)) return ResolveResult.Interrupted
                            continue
                        }
                        problems += "${spec.label()}: ${r.message}"
                        if (r.retryable) { retryable = true; retryAfter = retryAfter ?: r.retryAfterMs }
                        break
                    }
                }
            }
        }
        val msg = "Semua endpoint cadangan gagal — " + problems.joinToString("; ").take(400)
        return if (retryable) ResolveResult.Failed(msg, true, retryAfter) else ResolveResult.Unsupported(msg)
    }

    private fun tryEndpoint(spec: EndpointSpec, mediaUrl: String, kind: UrlKind, options: ProviderOptions, token: CancelToken): ResolveResult {
        val endpoint = spec.build(mediaUrl)
        UrlRules.validate(endpoint)?.let { return ResolveResult.Failed("endpoint tidak valid ($it)", false) }
        // UA browser seluler yang terbukti dipakai bot WA (func/ttdl.js); sebagian API menolak UA non-browser.
        val headers = linkedMapOf("Accept" to "application/json", "User-Agent" to BROWSER_UA)
        val body = spec.body(mediaUrl)
        if (body != null) headers["Content-Type"] = "application/x-www-form-urlencoded; charset=UTF-8"
        val method = if (spec.post) "POST" else "GET"
        return when (val r = transport.request(method, endpoint, body, headers, MAX_RESPONSE_BYTES, token)) {
            is HttpTransport.HttpResponse.Retry -> ResolveResult.Failed(r.message, true, r.retryAfterMs)
            is HttpTransport.HttpResponse.Fatal -> ResolveResult.Failed(r.message, false)
            HttpTransport.HttpResponse.Interrupted -> ResolveResult.Interrupted
            is HttpTransport.HttpResponse.Ok -> parse(r.code, r.body, r.retryAfterMs, origin(endpoint), mediaUrl, kind, options)
        }
    }

    private fun parse(code: Int, body: ByteArray, retryAfterMs: Long?, origin: String, mediaUrl: String, kind: UrlKind, options: ProviderOptions): ResolveResult {
        if (code == 429) return ResolveResult.Failed("dibatasi server (HTTP 429)", true, retryAfterMs)
        if (code >= 500) return ResolveResult.Failed("server bermasalah (HTTP $code)", true, retryAfterMs)
        if (code in 300..399) return ResolveResult.Failed("endpoint mengalihkan permintaan (HTTP $code)", false)
        val json = try { JSONObject(String(body, Charsets.UTF_8)) } catch (e: JSONException) {
            return ResolveResult.Failed("respons bukan JSON (HTTP $code)", false)
        }
        val all = MediaJsonPicker.pickAll(json, origin, options.audioOnly)
        val photos = slideshowPhotos(json, all, options.audioOnly)
        if (photos.isNotEmpty()) {
            val ext = UrlRules.extensionOf(photos[0]).takeIf { it in setOf("jpg", "jpeg", "png", "webp") } ?: "jpg"
            val name = (if (kind is UrlKind.TikTok) UrlClassifier.tiktokVideoId(mediaUrl) else null)?.let { "tiktok_${it}_1.$ext" }
            return ResolveResult.Resolved(photos[0], fileName = name, note = "slideshow: ${photos.size} foto", extraUrls = photos.drop(1))
        }
        if (all.isNotEmpty()) {
            val m = PickedMedia(all[0])
            val name = if (kind is UrlKind.TikTok) UrlClassifier.tiktokVideoId(mediaUrl)?.let { id ->
                val ext = UrlRules.extensionOf(m.url).ifEmpty { if (options.audioOnly) "mp3" else "mp4" }
                "tiktok_$id.$ext"
            } else null
            return ResolveResult.Resolved(m.url, fileName = name, note = m.note, alternates = all.drop(1).take(3))
        }
        MediaJsonPicker.pick(json, origin, options.audioOnly)?.let { m -> return ResolveResult.Resolved(m.url, note = m.note) }
        val msg = json.optString("msg", json.optString("message", json.optString("error", ""))).trim()
        return when {
            isRateLimit(msg) -> ResolveResult.Failed(msg.take(120), true, retryAfterMs)
            msg.isNotEmpty() -> ResolveResult.Unsupported(msg.take(120))
            else -> ResolveResult.Unsupported("respons tidak berisi URL media")
        }
    }

    /**
     * Coba URL utama lalu kandidat cadangan (mis. hdplay -> play, pola bot WA). Video harus lolos validasi magic byte
     * `ftyp` + ukuran > 10 KB; berkas rusak/HTML dibuang lalu lanjut ke kandidat berikutnya.
     */
    override fun download(entry: DownloadEntry, resolved: ResolveResult.Resolved, ctx: FetchContext): FetchOutcome {
        val urls = listOf(resolved.url) + resolved.alternates
        var last: FetchOutcome = FetchOutcome.Fatal("Tidak ada URL media")
        for ((i, u) in urls.withIndex()) {
            val out = fetchToPart(transport, u, ctx, maxBytes, rejectHtml = true, nameOverride = resolved.fileName, mimeOverride = resolved.mimeHint,
                extraHeaders = mediaHeaders(u))
            when (out) {
                FetchOutcome.Interrupted -> return out
                is FetchOutcome.Fetched -> {
                    if (looksValid(ctx, u)) return out
                    ctx.part.delete()
                    last = FetchOutcome.Fatal("Berkas hasil unduhan bukan video valid (${UrlRules.extensionOf(u).ifEmpty { "?" }})")
                }
                else -> {
                    last = out
                    ctx.part.delete()
                }
            }
            if (i < urls.lastIndex && ctx.token.isCancelled) return FetchOutcome.Interrupted
        }
        return last
    }

    /** mp4/m4v/mov: kotak `ftyp` di byte 4..8 dan ukuran > 10 KB. Format lain hanya diperiksa tidak kosong. */
    private fun looksValid(ctx: FetchContext, url: String): Boolean {
        val f = ctx.part.file
        if (!f.isFile || f.length() < 1_000) return false
        if (UrlRules.extensionOf(url) !in setOf("mp4", "m4v", "mov")) return true
        if (f.length() < 10_000) return false
        val head = ByteArray(12)
        val n = runCatching { f.inputStream().use { it.read(head) } }.getOrDefault(-1)
        return n >= 8 && String(head, 4, 4, Charsets.ISO_8859_1) == "ftyp"
    }

    /** Uji satu baris/semua endpoint (tombol "Tes endpoint"): panggil dengan URL contoh dan laporkan per endpoint. */
    fun probeAll(sampleUrl: String, token: CancelToken): List<String> {
        val prepared = UrlClassifier.prepare(sampleUrl) { expandShortlink(it, token) }
        val specs = applicable(prepared.kind)
        if (specs.isEmpty()) return listOf("Tidak ada endpoint aktif untuk tautan contoh")
        val opts = ProviderOptions(DownloadTarget.MEDIA)
        return specs.map { spec ->
            val r = tryEndpoint(spec, prepared.url, prepared.kind, opts, token)
            val text = when (r) {
                is ResolveResult.Resolved -> "✓ URL media ditemukan"
                is ResolveResult.Unsupported -> "✗ ${r.reason}"
                is ResolveResult.Failed -> "✗ ${r.message}"
                ResolveResult.Interrupted -> "dibatalkan"
            }
            "${spec.label()}: $text"
        }
    }

    /**
     * Uji SATU endpoint (tombol "Tes" per baris di Manajer Endpoint) dengan tautan contoh apa pun.
     * Mengembalikan satu baris hasil yang bisa dibaca pengguna. Aman dipanggil dari thread pekerja.
     */
    fun probeSpec(spec: EndpointSpec, sampleUrl: String, token: CancelToken): String {
        val prepared = UrlClassifier.prepare(sampleUrl) { expandShortlink(it, token) }
        if (prepared.kind is UrlKind.Unsupported) return "✗ tautan contoh tidak valid: ${(prepared.kind as UrlKind.Unsupported).reason}"
        val platform = platformOf(prepared.kind)
        val note = if (!spec.appliesTo(platform)) " (endpoint khusus ${spec.scope}, tautan contoh $platform — tidak akan dipakai untuk tautan ini)" else ""
        val r = tryEndpoint(spec, prepared.url, prepared.kind, ProviderOptions(DownloadTarget.MEDIA), token)
        val text = when (r) {
            is ResolveResult.Resolved -> "✓ URL media ditemukan"
            is ResolveResult.Unsupported -> "✗ ${r.reason}"
            is ResolveResult.Failed -> "✗ ${r.message}"
            ResolveResult.Interrupted -> "dibatalkan"
        }
        return text + note
    }

    private fun expandShortlink(short: String, token: CancelToken): String? = ShortlinkExpander(transport).expand(short, token)

    /** UA browser + Referer situs asal API; tanpa ini CDN TikTok sering menjawab 403 (penyebab utama unduhan gagal). */
    private fun mediaHeaders(mediaUrl: String): Map<String, String> =
        linkedMapOf("User-Agent" to BROWSER_UA, "Accept" to "*/*", "Referer" to origin(mediaUrl).ifEmpty { "https://www.tiktok.com" } + "/")

    private fun origin(url: String): String = runCatching { val u = URI(url); "${u.scheme}://${u.host}" }.getOrDefault("")

    private fun isRateLimit(msg: String): Boolean {
        val m = msg.lowercase()
        return "limit" in m || "too many" in m || "429" in m || "rate" in m && "exceed" in m
    }

    companion object {
        const val ID = "backup-endpoints"
        private val AUDIO_EXT = setOf("mp3", "m4a", "aac", "ogg", "wav")

        /**
         * Slideshow/foto: API (mis. tikwm) mengisi `play` dengan musik .mp3 — bila semua kandidat hanya audio dan ada foto,
         * kembalikan foto (bukan musiknya). Kosong = bukan slideshow. Murni, bisa diuji.
         */
        fun slideshowPhotos(json: JSONObject, candidates: List<String>, audioOnly: Boolean): List<String> =
            if (audioOnly || !candidates.all { UrlRules.extensionOf(it) in AUDIO_EXT }) emptyList() else MediaJsonPicker.images(json)
        const val MAX_RESPONSE_BYTES = 512 * 1024
        const val RATE_LIMIT_PAUSE_MS = 1_300L
        const val BROWSER_UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Mobile Safari/537.36"
    }
}
