package com.vails.core.downloader.provider

import com.vails.core.downloader.CancelToken
import com.vails.core.downloader.DownloadEntry
import com.vails.core.downloader.DownloadLimits
import com.vails.core.downloader.DownloadTarget
import com.vails.core.downloader.UrlClassifier
import com.vails.core.downloader.UrlRules
import com.vails.core.downloader.engine.FetchContext
import com.vails.core.downloader.engine.FetchOutcome
import com.vails.core.downloader.exec.HttpTransport
import java.net.URI

/**
 * Pinterest tanpa API pihak ketiga: baca halaman pin (`pinterest.com/pin/<id>` atau shortlink `pin.it/...`),
 * ambil video (`v1.pinimg.com/videos/…/….mp4` (host v-angka pinimg.com)) atau gambar asli (`i.pinimg.com/originals/...`) dari meta `og:*`/JSON halaman.
 * Hanya untuk pin tunggal; pencarian kata kunci (`.pin <query>` di bot WA) belum didukung. Bila Pinterest mengubah
 * markup atau meminta login, provider melapor "tidak didukung" dan rantai lanjut ke API utama/cadangan.
 */
class PinterestProvider(
    private val transport: HttpTransport,
    private val maxBytes: Long = DownloadLimits.MAX_BYTES,
) : DownloadProvider {

    override val id = ID
    override val label = "Pinterest (halaman pin)"

    override fun availability(): Availability = Availability.Ready

    override fun cannotHandleReason(url: String, options: ProviderOptions): String? {
        if (options.target == DownloadTarget.ARCHIVE || options.target == DownloadTarget.PLUGIN) return "hanya untuk tautan media"
        val clean = UrlRules.withoutFragment(url)
        UrlRules.validate(clean)?.let { return it }
        val host = UrlClassifier.hostOf(clean) ?: return "URL tidak punya host"
        if (!isPinterestHost(host)) return "bukan tautan Pinterest"
        if (host == "pin.it" || host.endsWith(".pin.it")) return null
        return if (PIN_PATH.containsMatchIn(pathOf(clean))) null else "bukan tautan satu pin (papan/profil belum didukung)"
    }

    override fun resolve(url: String, options: ProviderOptions, token: CancelToken): ResolveResult {
        if (options.audioOnly) return ResolveResult.Unsupported("Pinterest tidak menyediakan audio terpisah")
        var current = UrlRules.withoutFragment(url)
        for (hop in 0..MAX_HOPS) {
            if (token.isCancelled) return ResolveResult.Interrupted
            when (val r = transport.request("GET", current, null, HEADERS, MAX_HTML_BYTES, token)) {
                is HttpTransport.HttpResponse.Retry -> return ResolveResult.Failed(r.message, true, r.retryAfterMs)
                is HttpTransport.HttpResponse.Fatal -> return ResolveResult.Failed(r.message, false)
                HttpTransport.HttpResponse.Interrupted -> return ResolveResult.Interrupted
                is HttpTransport.HttpResponse.Ok -> {
                    when {
                        r.code in 300..399 -> {
                            val loc = r.location?.trim().orEmpty()
                            val next = runCatching { URI(current).resolve(loc).toString() }.getOrNull()
                                ?: return ResolveResult.Failed("pengalihan Pinterest tidak valid", false)
                            if (UrlRules.validate(next) != null || !isPinterestHost(UrlClassifier.hostOf(next).orEmpty()))
                                return ResolveResult.Unsupported("pengalihan ke situs lain ditolak")
                            current = next
                        }
                        r.code == 404 || r.code == 410 -> return ResolveResult.Unsupported("pin tidak ditemukan atau privat (HTTP ${r.code})")
                        r.code == 429 -> return ResolveResult.Failed("dibatasi Pinterest (HTTP 429)", true, r.retryAfterMs)
                        r.code >= 500 -> return ResolveResult.Failed("server Pinterest bermasalah (HTTP ${r.code})", true, r.retryAfterMs)
                        r.code !in 200..299 -> return ResolveResult.Unsupported("Pinterest menolak (HTTP ${r.code})")
                        else -> return parse(String(r.body, Charsets.UTF_8), current)
                    }
                }
            }
        }
        return ResolveResult.Failed("terlalu banyak pengalihan Pinterest", false)
    }

    private fun parse(rawHtml: String, pageUrl: String): ResolveResult {
        val html = unescape(rawHtml)
        val pinId = PIN_ID.find(pageUrl)?.groupValues?.get(1) ?: "pin"
        val videos = findVideos(html)
        if (videos.isNotEmpty()) {
            return ResolveResult.Resolved(videos[0], fileName = "pinterest_$pinId.mp4", alternates = videos.drop(1).take(3), note = "video pin")
        }
        val image = metaContent(html, "og:image")
        if (image != null && image.startsWith("https://") && UrlRules.validate(image) == null) {
            val original = upgradeToOriginal(image)
            val alt = if (original != image) listOf(image) else emptyList()
            val ext = UrlRules.extensionOf(original).ifEmpty { "jpg" }
            return ResolveResult.Resolved(original, fileName = "pinterest_$pinId.$ext", alternates = alt, note = "gambar pin")
        }
        return ResolveResult.Unsupported("halaman pin tidak memuat media (mungkin perlu login atau markup berubah)")
    }

    /** `…/236x/…`, `…/736x/…` → `…/originals/…` (jika tidak ada, kandidat resolusi awal dicoba sebagai cadangan). */
    internal fun upgradeToOriginal(url: String): String = SIZED_PATH.replace(url) { "/originals/" }

    internal fun findVideos(html: String): List<String> {
        val all = VIDEO_URL.findAll(html).map { it.value }.distinct().filter { UrlRules.validate(it) == null }.toList()
        val fromMeta = metaContent(html, "og:video")?.takeIf { it.startsWith("https://") && it.endsWith(".mp4") }
        val ordered = (listOfNotNull(fromMeta) + all.sortedByDescending { score(it) }).distinct()
        return ordered
    }

    private fun score(u: String): Int = when {
        "720p" in u -> 100
        "/expmp4/" in u || "exp" in u.substringAfter("/videos/").substringBefore('/') -> 80
        "480p" in u -> 60
        "360p" in u -> 40
        else -> 20
    }

    internal fun metaContent(html: String, property: String): String? {
        val p = Regex.escape(property)
        val a = Regex("""<meta[^>]+(?:property|name)=["']$p["'][^>]*content=["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(html)
        val b = Regex("""<meta[^>]+content=["']([^"']+)["'][^>]*(?:property|name)=["']$p["']""", RegexOption.IGNORE_CASE).find(html)
        return (a ?: b)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
    }

    override fun download(entry: DownloadEntry, resolved: ResolveResult.Resolved, ctx: FetchContext): FetchOutcome {
        val urls = listOf(resolved.url) + resolved.alternates
        var last: FetchOutcome = FetchOutcome.Fatal("Tidak ada URL media Pinterest")
        for ((i, u) in urls.withIndex()) {
            when (val out = fetchToPart(transport, u, ctx, maxBytes, rejectHtml = true, nameOverride = resolved.fileName?.let { renameExt(it, u) }, mimeOverride = null,
                extraHeaders = mapOf("User-Agent" to HttpTransport.BROWSER_UA))) {
                FetchOutcome.Interrupted -> return out
                is FetchOutcome.Fetched -> {
                    if (looksValid(ctx, u)) return out
                    ctx.part.delete()
                    last = FetchOutcome.Fatal("Berkas Pinterest tidak valid (${UrlRules.extensionOf(u).ifEmpty { "?" }})")
                }
                else -> { last = out; ctx.part.delete() }
            }
            if (i < urls.lastIndex && ctx.token.isCancelled) return FetchOutcome.Interrupted
        }
        return last
    }

    /** Nama berkas mengikuti ekstensi URL yang benar-benar diunduh (cadangan bisa berbeda ekstensi dari kandidat utama). */
    private fun renameExt(name: String, url: String): String {
        val ext = UrlRules.extensionOf(url)
        return if (ext.isEmpty()) name else name.substringBeforeLast('.', name) + "." + ext
    }

    private fun looksValid(ctx: FetchContext, url: String): Boolean {
        val f = ctx.part.file
        if (!f.isFile || f.length() < 500) return false
        if (UrlRules.extensionOf(url) != "mp4") return true
        if (f.length() < 10_000) return false
        val head = ByteArray(12)
        val n = runCatching { f.inputStream().use { it.read(head) } }.getOrDefault(-1)
        return n >= 8 && String(head, 4, 4, Charsets.ISO_8859_1) == "ftyp"
    }

    private fun isPinterestHost(host: String): Boolean =
        host == "pin.it" || host.endsWith(".pin.it") || host.startsWith("pinterest.") || ".pinterest." in host

    private fun pathOf(url: String): String = runCatching { URI(url).path.orEmpty() }.getOrDefault("")

    private fun unescape(s: String): String =
        s.replace("\\/", "/").replace("\\u002F", "/").replace("\\u0026", "&").replace("&amp;", "&")

    companion object {
        const val ID = "pinterest"
        private const val MAX_HOPS = 4
        private const val MAX_HTML_BYTES = 2 * 1024 * 1024
        private val PIN_PATH = Regex("""^/(?:[a-z]{2}/)?pin/[^/]+""", RegexOption.IGNORE_CASE)
        private val PIN_ID = Regex("""/pin/(?:[^/]*--)?(\d{5,25})""")
        private val VIDEO_URL = Regex("""https://v\d*\.pinimg\.com/videos/[^"'\\\s<>]+?\.mp4""")
        private val SIZED_PATH = Regex("""/\d{2,4}x(?:\d{2,4})?/""")
        private val HEADERS = mapOf(
            "Accept" to "text/html,application/xhtml+xml",
            "Accept-Language" to "en-US,en;q=0.8",
            "User-Agent" to BackupEndpointProvider.BROWSER_UA,
        )
    }
}
