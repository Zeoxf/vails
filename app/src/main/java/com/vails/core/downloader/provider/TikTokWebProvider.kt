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
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.net.URI

/**
 * Jalur TikTok TANPA API pihak ketiga (cadangan bila tikwm & kawan-kawan mati/diblokir). Pola yang sama dengan yt-dlp,
 * versi ringan: buka halaman video TikTok seperti browser seluler, baca JSON `__UNIVERSAL_DATA_FOR_REHYDRATION__`,
 * ambil alamat video/foto, lalu unduh dengan cookie halaman itu (CDN TikTok menolak permintaan tanpa cookie/UA browser).
 *
 * Batasan jujur: TikTok sering mengubah markup & memblokir IP tertentu; video privat/login/wilayah → [ResolveResult.Unsupported]
 * dan rantai lanjut ke jalur berikutnya. Tidak ada kredensial, tidak ada login.
 */
class TikTokWebProvider(
    private val transport: HttpTransport,
    private val maxBytes: Long = DownloadLimits.MAX_BYTES,
) : DownloadProvider {

    override val id = ID
    override val label = "TikTok langsung (halaman web)"

    override fun availability(): Availability = Availability.Ready

    override fun cannotHandleReason(url: String, options: ProviderOptions): String? {
        if (options.target == DownloadTarget.ARCHIVE || options.target == DownloadTarget.PLUGIN) return "hanya untuk tautan media"
        return if (UrlClassifier.classify(UrlRules.withoutFragment(url)) is UrlKind.TikTok) null else "bukan tautan TikTok"
    }

    override fun resolve(url: String, options: ProviderOptions, token: CancelToken): ResolveResult {
        val expander = ShortlinkExpander(transport)
        val prepared = UrlClassifier.prepare(UrlRules.withoutFragment(url)) { expander.expand(it, token) }
        if (prepared.kind !is UrlKind.TikTok) return ResolveResult.Unsupported("bukan tautan TikTok")

        val cookies = LinkedHashMap<String, String>()
        var current = prepared.url
        var html: String? = null
        for (hop in 0..MAX_HOPS) {
            if (token.isCancelled) return ResolveResult.Interrupted
            if (!isTikTokHost(current)) return ResolveResult.Unsupported("tautan dialihkan ke luar TikTok")
            val headers = linkedMapOf(
                "User-Agent" to HttpTransport.BROWSER_UA,
                "Accept" to "text/html,application/xhtml+xml;q=0.9,*/*;q=0.8",
                "Accept-Language" to "en-US,en;q=0.9",
            )
            if (cookies.isNotEmpty()) headers["Cookie"] = cookieHeader(cookies)
            when (val r = transport.request("GET", current, null, headers, MAX_PAGE_BYTES, token)) {
                is HttpTransport.HttpResponse.Retry -> return ResolveResult.Failed(r.message, true, r.retryAfterMs)
                is HttpTransport.HttpResponse.Fatal -> return ResolveResult.Failed(r.message, false)
                HttpTransport.HttpResponse.Interrupted -> return ResolveResult.Interrupted
                is HttpTransport.HttpResponse.Ok -> {
                    r.cookies.forEach { c -> cookies[c.substringBefore('=')] = c.substringAfter('=') }
                    when {
                        r.code in 300..399 -> {
                            val loc = r.location?.trim().orEmpty()
                            current = runCatching { URI(current).resolve(loc).toString() }.getOrNull()
                                ?.takeIf { UrlRules.validate(it) == null } ?: return ResolveResult.Failed("redirect TikTok tidak valid", false)
                        }
                        r.code == 429 -> return ResolveResult.Failed("TikTok membatasi permintaan (HTTP 429)", true, r.retryAfterMs)
                        r.code >= 500 -> return ResolveResult.Failed("TikTok bermasalah (HTTP ${r.code})", true, r.retryAfterMs)
                        r.code != 200 -> return ResolveResult.Unsupported("TikTok menolak (HTTP ${r.code}) — IP/wilayah diblokir atau perlu login")
                        else -> { html = String(r.body, Charsets.UTF_8); break }
                    }
                }
            }
        }
        val page = html ?: return ResolveResult.Failed("terlalu banyak redirect TikTok", false)
        val parsed = TikTokPageParser.parse(page)
            ?: return ResolveResult.Unsupported("halaman TikTok tidak berisi data video (markup berubah atau perlu login)")
        parsed.statusMessage()?.let { return ResolveResult.Unsupported(it) }

        val videoId = parsed.id ?: UrlClassifier.tiktokVideoId(current) ?: UrlClassifier.tiktokVideoId(prepared.url)
        val dlHeaders = linkedMapOf(
            "User-Agent" to HttpTransport.BROWSER_UA,
            "Accept" to "*/*",
            "Referer" to "https://www.tiktok.com/",
        )
        if (cookies.isNotEmpty()) dlHeaders["Cookie"] = cookieHeader(cookies)

        fun name(ext: String, suffix: String = "") = videoId?.let { "tiktok_$it$suffix.$ext" }
        if (options.audioOnly) {
            val a = parsed.audioUrl ?: return ResolveResult.Unsupported("video ini tidak menyertakan audio terpisah")
            return ResolveResult.Resolved(a, fileName = name(UrlRules.extensionOf(a).ifEmpty { "mp3" }), headers = dlHeaders)
        }
        if (parsed.videoUrls.isNotEmpty()) {
            val first = parsed.videoUrls.first()
            return ResolveResult.Resolved(first, fileName = name(UrlRules.extensionOf(first).takeIf { it in VIDEO_EXT } ?: "mp4"),
                alternates = parsed.videoUrls.drop(1).take(3), headers = dlHeaders)
        }
        if (parsed.imageUrls.isNotEmpty()) {
            val first = parsed.imageUrls.first()
            return ResolveResult.Resolved(first, fileName = name(UrlRules.extensionOf(first).takeIf { it in IMAGE_EXT } ?: "jpg", "_1"),
                note = "slideshow: ${parsed.imageUrls.size} foto", headers = dlHeaders,
                extraUrls = parsed.imageUrls.drop(1))
        }
        return ResolveResult.Unsupported("tidak ada alamat video/foto di halaman TikTok")
    }

    /** Video wajib `ftyp` + > 10 KB; kandidat rusak/HTML dibuang lalu lanjut kandidat berikutnya (pola bot WA). */
    override fun download(entry: DownloadEntry, resolved: ResolveResult.Resolved, ctx: FetchContext): FetchOutcome {
        val urls = listOf(resolved.url) + resolved.alternates
        var last: FetchOutcome = FetchOutcome.Fatal("Tidak ada URL media")
        for ((i, u) in urls.withIndex()) {
            when (val out = fetchToPart(transport, u, ctx, maxBytes, rejectHtml = true, nameOverride = resolved.fileName,
                mimeOverride = resolved.mimeHint, extraHeaders = resolved.headers)) {
                FetchOutcome.Interrupted -> return out
                is FetchOutcome.Fetched -> {
                    if (partLooksValid(ctx.part.file, u)) return out
                    ctx.part.delete()
                    last = FetchOutcome.Fatal("Berkas hasil unduhan bukan media valid")
                }
                else -> { last = out; ctx.part.delete() }
            }
            if (i < urls.lastIndex && ctx.token.isCancelled) return FetchOutcome.Interrupted
        }
        return last
    }

    private fun cookieHeader(c: Map<String, String>) = c.entries.joinToString("; ") { "${it.key}=${it.value}" }

    private fun isTikTokHost(url: String): Boolean {
        val h = UrlClassifier.hostOf(url) ?: return false
        return h == "tiktok.com" || h.endsWith(".tiktok.com")
    }

    companion object {
        const val ID = "tiktok-web"
        private const val MAX_HOPS = 4
        private const val MAX_PAGE_BYTES = 4 * 1024 * 1024
        private val VIDEO_EXT = setOf("mp4", "m4v", "mov", "webm")
        private val IMAGE_EXT = setOf("jpg", "jpeg", "png", "webp")
    }
}

/** mp4/m4v/mov: kotak `ftyp` di byte 4..8 dan ukuran > 10 KB. Gambar/format lain: cukup tidak kosong. */
internal fun partLooksValid(f: java.io.File, url: String): Boolean {
    if (!f.isFile || f.length() < 1_000) return false
    if (UrlRules.extensionOf(url) !in setOf("mp4", "m4v", "mov")) return true
    if (f.length() < 10_000) return false
    val head = ByteArray(12)
    val n = runCatching { f.inputStream().use { it.read(head) } }.getOrDefault(-1)
    return n >= 8 && String(head, 4, 4, Charsets.ISO_8859_1) == "ftyp"
}

/** Murni (org.json saja, tanpa jaringan) → bisa diuji. Membaca data video dari HTML halaman TikTok. */
object TikTokPageParser {
    class Parsed(
        val id: String?,
        val videoUrls: List<String>,
        val imageUrls: List<String>,
        val audioUrl: String?,
        val statusCode: Int,
        val statusMsg: String?,
    ) {
        /** null = ada data; selain itu alasan konten tidak tersedia (kode 10000+ = dihapus/privat/wilayah). */
        fun statusMessage(): String? {
            if (videoUrls.isNotEmpty() || imageUrls.isNotEmpty()) return null
            return when {
                statusCode == 10204 -> "video dihapus atau tidak ada"
                statusCode == 10222 -> "video privat"
                statusCode == 10216 -> "video dibatasi wilayah"
                statusCode >= 10000 -> "TikTok melaporkan konten tidak tersedia (kode $statusCode${statusMsg?.let { ": $it" }.orEmpty()})"
                else -> null
            }
        }
    }

    private val SCRIPT = Regex(
        """<script[^>]*\bid="(__UNIVERSAL_DATA_FOR_REHYDRATION__|SIGI_STATE)"[^>]*>(.*?)</script>""",
        setOf(RegexOption.DOT_MATCHES_ALL),
    )

    fun parse(html: String): Parsed? {
        for (m in SCRIPT.findAll(html)) {
            val json = try { JSONObject(m.groupValues[2]) } catch (e: JSONException) { continue }
            val r = if (m.groupValues[1] == "SIGI_STATE") fromSigi(json) else fromUniversal(json)
            if (r != null) return r
        }
        return null
    }

    private fun fromUniversal(root: JSONObject): Parsed? {
        val detail = root.optJSONObject("__DEFAULT_SCOPE__")?.optJSONObject("webapp.video-detail") ?: return null
        val item = detail.optJSONObject("itemInfo")?.optJSONObject("itemStruct")
        return build(item, detail.optInt("statusCode", 0), detail.optString("statusMsg", "").ifEmpty { null })
    }

    private fun fromSigi(root: JSONObject): Parsed? {
        val items = root.optJSONObject("ItemModule") ?: return null
        val first = items.keys().asSequence().firstOrNull()?.let { items.optJSONObject(it) } ?: return null
        return build(first, 0, null)
    }

    private fun build(item: JSONObject?, status: Int, msg: String?): Parsed? {
        if (item == null) return if (status != 0) Parsed(null, emptyList(), emptyList(), null, status, msg) else null
        val video = item.optJSONObject("video")
        val videos = ArrayList<String>()
        // Bitrate tertinggi dulu (bitrateInfo), lalu playAddr, downloadAddr terakhir (kadang berwatermark).
        video?.optJSONArray("bitrateInfo")?.let { arr ->
            val list = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.sortedByDescending { it.optLong("Bitrate", 0L) }
            for (b in list) b.optJSONObject("PlayAddr")?.optJSONArray("UrlList")?.let { addAll(videos, it) }
        }
        video?.optString("playAddr", "")?.let { add(videos, it) }
        video?.optString("downloadAddr", "")?.let { add(videos, it) }

        val images = ArrayList<String>()
        item.optJSONObject("imagePost")?.optJSONArray("images")?.let { arr ->
            for (i in 0 until arr.length()) {
                val urls = arr.optJSONObject(i)?.optJSONObject("imageURL")?.optJSONArray("urlList") ?: continue
                for (j in 0 until urls.length()) { val u = urls.optString(j); if (ok(u)) { images += u; break } }
            }
        }
        val audio = item.optJSONObject("music")?.optString("playUrl", "")?.takeIf { ok(it) }
        return Parsed(item.optString("id", "").ifEmpty { null }, videos.distinct(), images.distinct(), audio, status, msg)
    }

    private fun addAll(out: MutableList<String>, arr: JSONArray) { for (i in 0 until arr.length()) add(out, arr.optString(i)) }
    private fun add(out: MutableList<String>, u: String) { if (ok(u)) out += u }
    private fun ok(u: String) = u.startsWith("https://") && UrlRules.validate(u) == null
}
