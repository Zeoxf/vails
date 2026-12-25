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
import com.vails.core.downloader.registry.AdapterType
import com.vails.core.downloader.registry.AuthScheme
import com.vails.core.downloader.registry.EndpointHealthStore
import com.vails.core.downloader.registry.HostPolicy
import com.vails.core.downloader.registry.Outcome
import com.vails.core.downloader.registry.ProviderDescriptor
import com.vails.core.downloader.registry.ProviderSource
import com.vails.core.downloader.registry.RawProviderRegistry
import com.vails.core.downloader.registry.RequestMode
import com.vails.core.downloader.registry.SampleUrls
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * Rantai resolver multi-API (id `api-chain`) — pengganti `configurable-api` + `backup-endpoints`.
 * Sumber daftar (berurutan): Settings lama (API utama + baris cadangan buatan sendiri) → registry Raw/cache/bawaan + lapisan pengguna.
 * Setiap provider dicoba BERURUTAN menurut prioritas; endpoint yang sedang "cooldown" (gagal berulang) ditunda ke pass terakhir.
 * Satu endpoint gagal tidak menghentikan rantai. Hasil bisa tunggal maupun carousel/picker (video, foto, audio) + metadata.
 */
class ApiResolverChain(
    private val transport: HttpTransport,
    private val registry: RawProviderRegistry,
    private val health: EndpointHealthStore,
    private val settings: () -> ProviderSettings,
    private val dns: HostPolicy.Resolver = HostPolicy.SYSTEM,
    private val log: (String) -> Unit = {},
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val maxBytes: Long = DownloadLimits.MAX_BYTES,
) : DownloadProvider {

    override val id = ID
    override val label = "API resolver chain"

    data class ProbeResult(val ok: Boolean, val latencyMs: Long, val message: String)

    private class Prepared(val url: String, val kind: UrlKind, val platform: String, val ref: PostRef)

    private val lastCall = ConcurrentHashMap<String, Long>()
    private val dnsCache = ConcurrentHashMap<String, Pair<Long, String?>>()

    // ------------------------------------------------------------------ daftar provider efektif

    /** Settings lama + registry efektif. Dedup menurut adapter+mode+endpoint (urutan pertama menang). */
    fun providers(): List<ProviderDescriptor> {
        val seen = HashSet<String>()
        return (legacy(settings()) + registry.effective().providers).filter { seen.add(it.dedupKey()) }
    }

    private fun active(): List<ProviderDescriptor> = providers().filter { it.enabled }

    private fun apiProviders(): List<ProviderDescriptor> = active().filter { it.adapter != AdapterType.DIRECT_HTTP }

    override fun availability(): Availability =
        if (apiProviders().isEmpty()) Availability.NotReady("tidak ada provider API aktif (Settings → Downloader → Registry)") else Availability.Ready

    override fun cannotHandleReason(url: String, options: ProviderOptions): String? {
        (availability() as? Availability.NotReady)?.let { return it.reason }
        if (options.target == DownloadTarget.ARCHIVE || options.target == DownloadTarget.PLUGIN) return "hanya untuk tautan media"
        val cleaned = UrlClassifier.clean(UrlRules.withoutFragment(url))
        val kind = UrlClassifier.classify(cleaned)
        if (kind is UrlKind.DirectOrGitHub) return "tautan berkas langsung/GitHub ditangani HTTP langsung"
        if (kind is UrlKind.Unsupported) return kind.reason
        val host = UrlClassifier.hostOf(cleaned) ?: return "URL tidak punya host"
        val all = providers()
        if (all.any { it.adapter != AdapterType.DIRECT_HTTP && it.endpointHost() == host }) return "tautan menunjuk ke host API itu sendiri (hasil resolve)"
        if (all.any { it.enabled && it.adapter == AdapterType.DIRECT_HTTP && it.matchesHost(host) }) return null
        if (applicable(apiProviders(), platformOf(kind)).isEmpty()) return "tidak ada provider aktif untuk platform ${platformOf(kind)}"
        return null
    }

    private fun platformOf(kind: UrlKind): String = when (kind) {
        is UrlKind.TikTok -> "tiktok"
        is UrlKind.SocialConfigurable -> kind.platform.lowercase()
        else -> ""
    }

    private fun applicable(list: List<ProviderDescriptor>, platform: String) = list.filter { it.appliesTo(platform) }

    // ------------------------------------------------------------------ resolve

    override fun resolve(url: String, options: ProviderOptions, token: CancelToken): ResolveResult {
        val t0 = clock()
        registry.ensureFresh(token)?.let { r -> log("registry: ${r.outcome} ${r.message}") }
        val eff = registry.effective()
        val trace = ArrayList<String>()
        fun stage(msg: String) = log("resolve ${ProviderRegistry.hostLabel(url)}: $msg")
        stage("registry=${eff.status.origin.label} (${eff.providers.size} provider)")

        val prepared = prepare(url, token)
        val host = UrlClassifier.hostOf(prepared.url).orEmpty()
        providers().firstOrNull { it.enabled && it.adapter == AdapterType.DIRECT_HTTP && it.matchesHost(host) }?.let { d ->
            if (!MediaItemExtractor.isPageUrl(prepared.url, "")) {
                stage("aturan host langsung ${d.id}")
                return ResolveResult.Resolved(UrlRules.withoutFragment(prepared.url), trace = "host langsung")
            }
        }
        val plan = applicable(apiProviders(), prepared.platform)
        if (plan.isEmpty()) return ResolveResult.Unsupported("tidak ada provider aktif untuk ${prepared.platform.ifEmpty { host }}")
        stage("platform=${prepared.platform.ifEmpty { "?" }} kandidat=${plan.size}")

        val healthy = plan.filterNot { health.isCooling(it.id) }
        val cooled = plan.filter { health.isCooling(it.id) }
        val problems = ArrayList<String>()
        var retryable = false
        var retryAfter: Long? = null

        fun pass(list: List<ProviderDescriptor>, last: Boolean): ResolveResult? {
            for (d in list) {
                if (token.isCancelled) return ResolveResult.Interrupted
                var tries = 0
                while (true) {
                    val started = clock()
                    val a = attempt(d, prepared, options, token) ?: return ResolveResult.Interrupted
                    val ms = clock() - started
                    when (a) {
                        is AdapterResult.Media -> {
                            health.record(d.id, Outcome.OK, ms, "OK ${a.media.items.size} item")
                            trace += "${short(d)} ✓"
                            stage("${d.id} ✓ ${a.media.items.size} item ${ms}ms")
                            return toResolved(a.media, prepared, options, d, trace.joinToString(" → "))
                        }
                        is AdapterResult.Unsupported -> {
                            health.record(d.id, Outcome.UNSUPPORTED, ms, a.reason)
                            trace += "${short(d)} –"
                            problems += "${d.name}: ${a.reason}"
                            stage("${d.id} – ${a.reason}")
                        }
                        is AdapterResult.Failed -> {
                            if (a.rateLimited && tries < 2) {
                                tries++
                                health.record(d.id, Outcome.RATE_LIMITED, ms, a.message)
                                if (token.sleep(RATE_PAUSE_MS * tries)) return ResolveResult.Interrupted
                                continue
                            }
                            health.record(d.id, if (a.rateLimited) Outcome.RATE_LIMITED else Outcome.FAIL, ms, a.message)
                            trace += "${short(d)} ✗"
                            problems += "${d.name}: ${a.message}"
                            if (a.retryable) { retryable = true; retryAfter = retryAfter ?: a.retryAfterMs }
                            stage("${d.id} ✗ ${a.message} ${ms}ms")
                        }
                    }
                    break
                }
                if (last && problems.size >= MAX_LAST_PASS) break
            }
            return null
        }

        pass(healthy, last = false)?.let { return it }
        if (cooled.isNotEmpty()) {
            stage("pass terakhir: ${cooled.size} endpoint cooldown")
            pass(cooled.take(MAX_LAST_PASS), last = true)?.let { return it }
        }
        val msg = "Semua provider API gagal (${plan.size}) — " + problems.joinToString("; ").take(380)
        val tr = trace.joinToString(" → ")
        stage("selesai tanpa hasil ${clock() - t0}ms")
        return if (retryable) ResolveResult.Failed(msg, true, retryAfter, tr) else ResolveResult.Unsupported(msg, tr)
    }

    private fun short(d: ProviderDescriptor) = d.name.take(14)

    private fun prepare(url: String, token: CancelToken): Prepared {
        val p = UrlClassifier.prepare(UrlRules.withoutFragment(url)) { ShortlinkExpander(transport).expand(it, token) }
        val platform = platformOf(p.kind)
        return Prepared(p.url, p.kind, platform, PostRefs.parse(p.url, platform))
    }

    // ------------------------------------------------------------------ satu percobaan (null = dibatalkan)

    private fun attempt(d: ProviderDescriptor, p: Prepared, options: ProviderOptions, token: CancelToken): AdapterResult? {
        val sp = settings()
        val filled = fill(d.endpoint, p) ?: return AdapterResult.Unsupported("tidak bisa mengekstrak ID postingan dari tautan")
        UrlRules.validate(filled.substringBefore('?'))?.let { return AdapterResult.Failed("endpoint tidak valid ($it)", false) }
        val host = runCatching { URI(filled.substringBefore('?')).host }.getOrNull()?.lowercase()
            ?: return AdapterResult.Failed("endpoint tidak valid", false)
        if (host != d.endpointHost()) return AdapterResult.Failed("host endpoint berubah setelah pengisian template — ditolak", false)
        dnsProblem(host)?.let { return AdapterResult.Failed(it, false) }
        if (d.minIntervalMs > 0 && gate(host, d.minIntervalMs, token)) return null

        val headers = LinkedHashMap<String, String>()
        headers["Accept"] = "application/json"
        headers["User-Agent"] = HttpTransport.BROWSER_UA
        authHeader(d)?.let { headers["Authorization"] = it }
        val body: ByteArray?
        val method: String
        var target = filled
        when (d.mode) {
            RequestMode.POST_JSON -> {
                method = "POST"
                headers["Content-Type"] = "application/json"
                body = org.json.JSONObject()
                    .put("url", UrlRules.withoutFragment(p.url))
                    .put("videoQuality", options.videoQuality)
                    .put("downloadMode", if (options.audioOnly) "audio" else "auto")
                    .put("filenameStyle", "basic").toString().toByteArray(Charsets.UTF_8)
            }
            RequestMode.POST_FORM -> {
                method = "POST"
                headers["Content-Type"] = "application/x-www-form-urlencoded; charset=UTF-8"
                body = filled.substringAfter('?', "").toByteArray(Charsets.UTF_8)
                target = filled.substringBefore('?')
            }
            RequestMode.GET -> { method = "GET"; body = null }
        }
        lastCall[host] = clock()
        val resp = transport.request(method, target, body, headers, MAX_RESPONSE_BYTES, token)
        return when (resp) {
            HttpTransport.HttpResponse.Interrupted -> null
            is HttpTransport.HttpResponse.Retry -> AdapterResult.Failed(resp.message, true, resp.retryAfterMs)
            is HttpTransport.HttpResponse.Fatal -> AdapterResult.Failed(resp.message, false)
            is HttpTransport.HttpResponse.Ok ->
                if (d.adapter == AdapterType.COBALT_V1) CobaltV1Adapter.parse(resp.code, resp.body, resp.location, resp.retryAfterMs, p.url, p.platform, options.audioOnly)
                else GenericJsonAdapter.parse(resp.code, resp.body, resp.retryAfterMs, "https://$host", p.url, p.platform, options.audioOnly)
        }
    }

    private fun fill(template: String, p: Prepared): String? {
        var t = template
        if ("{id}" in t) t = t.replace("{id}", p.ref.id ?: return null)
        t = t.replace("{user}", p.ref.user ?: "i")
        return t.replace("{url}", URLEncoder.encode(p.url, "UTF-8")).replace("{rawurl}", p.url)
    }

    private fun authHeader(d: ProviderDescriptor): String? {
        val k = d.apiKey.trim()
        if (k.isEmpty()) return null
        return when (d.auth) {
            AuthScheme.BEARER -> if (k.startsWith("Bearer ", true)) k else "Bearer $k"
            else -> ConfigurableApiProvider.authHeader(k)
        }
    }

    /** true bila dibatalkan saat menunggu. */
    private fun gate(host: String, gapMs: Long, token: CancelToken): Boolean {
        val wait = (lastCall[host] ?: 0L) + gapMs - clock()
        return wait > 0 && token.sleep(wait)
    }

    private fun dnsProblem(host: String): String? {
        val now = clock()
        dnsCache[host]?.let { (at, res) -> if (now - at < DNS_TTL_MS) return res }
        val r = HostPolicy.dnsError(host, dns)
        dnsCache[host] = now to r
        return r
    }

    // ------------------------------------------------------------------ hasil → ResolveResult

    private fun toResolved(m: ExtractedMedia, p: Prepared, options: ProviderOptions, d: ProviderDescriptor, trace: String): ResolveResult {
        val mode = settings().pickerMode
        val audio = m.items.filter { it.kind == MediaKind.AUDIO }
        val visual = m.items.filter { it.kind != MediaKind.AUDIO }
        val list = when {
            options.audioOnly -> audio.ifEmpty { visual }
            visual.isEmpty() -> audio
            mode == PickerMode.FIRST_ONLY -> visual.take(1)
            mode == PickerMode.ALL_WITH_AUDIO || mode == PickerMode.ASK -> visual + audio.take(1)
            else -> visual
        }.take(1 + MAX_EXTRA_ITEMS)
        if (list.isEmpty()) return ResolveResult.Unsupported("respons tidak berisi media yang bisa diunduh", trace)
        val first = list.first()
        val ext = UrlRules.extensionOf(first.url).takeIf { it.length in 2..5 } ?: when (first.kind) {
            MediaKind.VIDEO -> "mp4"; MediaKind.PHOTO -> "jpg"; MediaKind.AUDIO -> "mp3"
        }
        val base = p.ref.id?.let { "${p.platform.ifEmpty { "media" }}_$it" }
        val name = base?.let { if (list.size > 1) "${it}_1.$ext" else "$it.$ext" }
        val meta = m.meta.copy(platform = p.platform.ifEmpty { null }, sourceUrl = UrlRules.withoutFragment(p.url))
        val note = listOfNotNull(m.note, "via ${d.name}").joinToString(" · ")
        return ResolveResult.Resolved(
            url = first.url, fileName = name, note = note, alternates = first.alternates,
            extraUrls = list.drop(1).map { it.url }, meta = meta.takeUnless { it.isEmpty && it.platform == null }, trace = trace,
        )
    }

    // ------------------------------------------------------------------ unduh

    override fun download(entry: DownloadEntry, resolved: ResolveResult.Resolved, ctx: FetchContext): FetchOutcome {
        val urls = listOf(resolved.url) + resolved.alternates
        var last: FetchOutcome = FetchOutcome.Fatal("Tidak ada URL media")
        for ((i, u) in urls.withIndex()) {
            val h = runCatching { URI(u).host }.getOrNull().orEmpty()
            val bad = dnsProblem(h)
            if (bad != null) { last = FetchOutcome.Fatal("URL media ditolak: $bad"); continue }
            val out = fetchToPart(transport, u, ctx, maxBytes, rejectHtml = true, nameOverride = resolved.fileName, mimeOverride = resolved.mimeHint,
                extraHeaders = mediaHeaders(u))
            when (out) {
                FetchOutcome.Interrupted -> return out
                is FetchOutcome.Fetched -> {
                    if (looksValid(ctx, u)) return out
                    ctx.part.delete()
                    last = FetchOutcome.Fatal("Berkas hasil unduhan bukan media valid (${UrlRules.extensionOf(u).ifEmpty { "?" }})")
                }
                else -> { last = out; ctx.part.delete() }
            }
            if (i < urls.lastIndex && ctx.token.isCancelled) return FetchOutcome.Interrupted
        }
        return last
    }

    private fun mediaHeaders(u: String): Map<String, String> =
        linkedMapOf("User-Agent" to HttpTransport.BROWSER_UA, "Accept" to "*/*", "Referer" to (runCatching { URI(u).let { "${it.scheme}://${it.host}" } }.getOrDefault("https://www.tiktok.com")) + "/")

    /** Periksa magic byte menurut ekstensi (atau semua format dikenal bila tanpa ekstensi). */
    private fun looksValid(ctx: FetchContext, url: String): Boolean {
        val f = ctx.part.file
        if (!f.isFile || f.length() < 1_000) return false
        val head = ByteArray(12)
        val n = runCatching { f.inputStream().use { it.read(head) } }.getOrDefault(-1)
        if (n < 8) return false
        return MediaMagic.matches(head, UrlRules.extensionOf(url), f.length())
    }

    // ------------------------------------------------------------------ tes ping

    /** Tes SATU provider dengan tautan contoh (tombol "Tes ping"). Hasilnya juga dicatat ke riwayat kesehatan. */
    fun probe(d: ProviderDescriptor, sampleUrl: String?, token: CancelToken): ProbeResult {
        val t0 = clock()
        fun fin(ok: Boolean, msg: String, outcome: Outcome?): ProbeResult {
            val ms = clock() - t0
            outcome?.let { health.record(d.id, it, ms, msg) }
            return ProbeResult(ok, ms, msg)
        }
        if (d.adapter == AdapterType.DIRECT_HTTP) return ProbeResult(true, 0, "aturan host (${d.hosts.size} host) — tanpa jaringan")
        val sample = sampleUrl?.takeIf { it.isNotBlank() } ?: SampleUrls.forDescriptor(d)
        if (d.adapter == AdapterType.COBALT_V1) {
            val headers = linkedMapOf("Accept" to "application/json", "User-Agent" to HttpTransport.BROWSER_UA)
            authHeader(d)?.let { headers["Authorization"] = it }
            dnsProblem(d.endpointHost().orEmpty())?.let { return fin(false, it, Outcome.FAIL) }
            return when (val r = transport.request("GET", d.endpoint, null, headers, 256 * 1024, token)) {
                HttpTransport.HttpResponse.Interrupted -> ProbeResult(false, 0, "dibatalkan")
                is HttpTransport.HttpResponse.Retry -> fin(false, "tidak terjangkau: ${r.message}", Outcome.FAIL)
                is HttpTransport.HttpResponse.Fatal -> fin(false, r.message, Outcome.FAIL)
                is HttpTransport.HttpResponse.Ok -> ConfigurableApiProvider.probeResult(r.code, r.body, r.location).let { fin(it.ok, it.message, if (it.ok) Outcome.OK else Outcome.FAIL) }
            }
        }
        val p = prepare(sample, token)
        if (!d.appliesTo(p.platform)) return ProbeResult(false, 0, "tautan contoh ${p.platform} tidak cocok dengan platform provider")
        val opts = ProviderOptions(DownloadTarget.MEDIA, settings().videoQuality, false)
        return when (val a = attempt(d, p, opts, token)) {
            null -> ProbeResult(false, 0, "dibatalkan")
            is AdapterResult.Media -> fin(true, "✓ ${a.media.items.size} item (${a.media.items.joinToString("+") { it.kind.name.lowercase() }.take(40)})", Outcome.OK)
            is AdapterResult.Unsupported -> fin(false, "– ${a.reason}", Outcome.UNSUPPORTED)
            is AdapterResult.Failed -> fin(false, "✗ ${a.message}", if (a.rateLimited) Outcome.RATE_LIMITED else Outcome.FAIL)
        }
    }

    companion object {
        const val ID = "api-chain"
        const val MAX_RESPONSE_BYTES = 512 * 1024
        const val RATE_PAUSE_MS = 1_300L
        const val MAX_LAST_PASS = 3
        const val DNS_TTL_MS = 5 * 60_000L
        /** Sama dengan batas DownloadScheduler.MAX_EXTRA (item carousel yang ikut diantrekan). */
        const val MAX_EXTRA_ITEMS = 30

        /** Settings lama → provider: API utama (Cobalt) + baris cadangan BUATAN pengguna (daftar bawaan lama tidak diduplikasi). */
        fun legacy(s: ProviderSettings): List<ProviderDescriptor> {
            val out = ArrayList<ProviderDescriptor>()
            if (s.apiConfigured) {
                out += ProviderDescriptor(
                    id = "legacy-cobalt", name = "API utama (Settings)", adapter = AdapterType.COBALT_V1, endpoint = s.apiBaseUrl.trim(),
                    mode = RequestMode.POST_JSON, priority = -1000, auth = if (s.apiKey.isBlank()) AuthScheme.NONE else AuthScheme.API_KEY,
                    source = ProviderSource.USER, apiKey = s.apiKey, notes = "dari Settings → Endpoint API",
                )
            }
            val text = s.backupEndpoints.trim()
            if (text.isNotEmpty() && text != EndpointSpec.DEFAULT_LINES.trim() && text != EndpointSpec.LEGACY_DEFAULT_LINES.trim()) {
                EndpointSpec.parse(text).specs.filter { it.enabled }.forEachIndexed { i, sp ->
                    val tpl = sp.template
                    out += ProviderDescriptor(
                        id = "legacy-ep-${i + 1}", name = sp.label().take(30), adapter = AdapterType.GENERIC_JSON_MEDIA, endpoint = tpl,
                        mode = if (sp.post) RequestMode.POST_FORM else RequestMode.GET, platforms = sp.scope?.let { setOf(it) } ?: emptySet(),
                        priority = -500 + i, source = ProviderSource.USER, minIntervalMs = if (sp.tikTokOnly) 1100 else 0, notes = "dari daftar endpoint cadangan lama",
                    )
                }
            }
            return out.filter { com.vails.core.downloader.registry.RegistryValidator.validate(it) == null }
        }
    }
}

/** Magic byte format media umum. Murni → diuji di JVM. */
object MediaMagic {
    fun matches(head: ByteArray, ext: String, size: Long): Boolean {
        fun s(off: Int, len: Int) = String(head, off, minOf(len, head.size - off), Charsets.ISO_8859_1)
        val ftyp = s(4, 4) == "ftyp"
        val jpg = (head[0].toInt() and 0xFF) == 0xFF && (head[1].toInt() and 0xFF) == 0xD8
        val png = (head[0].toInt() and 0xFF) == 0x89 && s(1, 3) == "PNG"
        val gif = s(0, 3) == "GIF"
        val webp = s(0, 4) == "RIFF" && s(8, 4) == "WEBP"
        val webm = (head[0].toInt() and 0xFF) == 0x1A && (head[1].toInt() and 0xFF) == 0x45
        val mp3 = s(0, 3) == "ID3" || ((head[0].toInt() and 0xFF) == 0xFF && (head[1].toInt() and 0xE0) == 0xE0)
        val ogg = s(0, 4) == "OggS"
        val wav = s(0, 4) == "RIFF" && s(8, 4) == "WAVE"
        return when (ext) {
            "mp4", "m4v", "mov", "m4a" -> ftyp && (ext == "m4a" || size >= 10_000)
            "jpg", "jpeg" -> jpg
            "png" -> png
            "gif" -> gif
            "webp" -> webp
            "webm", "mkv" -> webm
            "mp3" -> mp3
            "ogg", "opus" -> ogg
            "wav" -> wav
            else -> ftyp || jpg || png || gif || webp || webm || mp3 || ogg || wav || size >= 50_000  // tanpa ekstensi: format dikenal, atau cukup besar (HTML sudah ditolak lewat Content-Type)
        }
    }
}
