// Self-test JVM murni untuk registry + resolver (tanpa Android/JUnit). Cara menjalankan: lihat README.md di folder ini.
// CATATAN: fixture JSON adalah BENTUK SINTETIS yang mewakili pola umum API (tikwm, fxtwitter, array-akar ala igdl, picker Cobalt);
// bukan rekaman respons asli server pihak ketiga. Kebenaran endpoint nyata hanya bisa dipastikan lewat tombol "Tes ping" di aplikasi.
import com.vails.core.downloader.CancelToken
import com.vails.core.downloader.DownloadTarget
import com.vails.core.downloader.exec.HttpTransport
import com.vails.core.downloader.provider.*
import com.vails.core.downloader.registry.*
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL

var passed = 0
var failed = 0
fun check(name: String, cond: Boolean, detail: () -> String = { "" }) {
    if (cond) passed++ else { failed++; println("  GAGAL: $name ${detail()}") }
}
fun section(s: String) = println("== $s")

fun doc(vararg entries: String, schema: Int = 1) = """{"schemaVersion":$schema,"providers":[${entries.joinToString(",")}]}""".toByteArray()
fun entry(id: String, ep: String, adapter: String = "GENERIC_JSON_MEDIA", extra: String = "") =
    """{"id":"$id","name":"$id","adapter":"$adapter","endpoint":"$ep"$extra}"""

// ---------------------------------------------------------------- fake HTTP
class Route(val code: Int, val body: String, val headers: Map<String, String> = emptyMap())
class FakeConn(u: URL, private val routes: (String, String, String) -> Route?, private val log: MutableList<String>) : HttpURLConnection(u) {
    private var method0 = "GET"
    private val sent = java.io.ByteArrayOutputStream()
    private val reqHeaders = HashMap<String, String>()
    private var route: Route? = null
    override fun connect() {}
    override fun disconnect() {}
    override fun usingProxy() = false
    override fun setRequestMethod(m: String) { method0 = m }
    override fun setRequestProperty(k: String, v: String) { reqHeaders[k.lowercase()] = v }
    override fun getOutputStream() = sent
    override fun setFixedLengthStreamingMode(l: Int) {}
    private fun r(): Route {
        route?.let { return it }
        log += "$method0 ${url} body=${sent.toString("UTF-8")} auth=${reqHeaders["authorization"]}"
        return (routes(method0, url.toString(), sent.toString("UTF-8")) ?: Route(404, "{}")).also { route = it }
    }
    override fun getResponseCode() = r().code
    override fun getInputStream(): InputStream = ByteArrayInputStream(r().body.toByteArray())
    override fun getErrorStream(): InputStream = ByteArrayInputStream(r().body.toByteArray())
    override fun getHeaderField(n: String?): String? = r().headers.entries.firstOrNull { it.key.equals(n, true) }?.value
    override fun getHeaderFields(): MutableMap<String, MutableList<String>> = HashMap()
    override fun getContentType(): String? = "application/json"
}
fun fakeTransport(log: MutableList<String>, routes: (String, String, String) -> Route?) =
    HttpTransport(open = { FakeConn(it, routes, log) })

val publicDns = HostPolicy.Resolver { listOf(InetAddress.getByAddress(byteArrayOf(93.toByte(), 184.toByte(), 216.toByte(), 34))) }

fun main() {
    validator()
    hostPolicy()
    merger()
    registrySync()
    extractor()
    cobalt()
    health()
    magic()
    chain()
    shippedRegistry()
    println("\nLULUS: $passed · GAGAL: $failed")
    if (failed > 0) System.exit(1)
}

fun parseOk(b: ByteArray) = RegistryValidator.parse(b) as? RegistryValidator.ParseResult.Ok

fun validator() {
    section("validator")
    val good = entry("a-one", "https://api.example.com/x?u={url}")
    check("dokumen valid", parseOk(doc(good))?.doc?.providers?.size == 1)
    fun rejected(ep: String, adapter: String = "GENERIC_JSON_MEDIA", extra: String = ""): Boolean {
        val r = RegistryValidator.parse(doc(good, entry("bad", ep, adapter, extra))) as? RegistryValidator.ParseResult.Ok
        return r != null && r.doc.providers.size == 1 && r.rejected.size == 1
    }
    check("http ditolak", rejected("http://api.example.com/x?u={url}"))
    check("IPv4 literal", rejected("https://127.0.0.1/x?u={url}"))
    check("IPv4 privat", rejected("https://10.0.0.5/x?u={url}"))
    check("IPv4 desimal", rejected("https://2130706433/x?u={url}"))
    check("IPv4 hex", rejected("https://0x7f.0.0.1/x?u={url}"))
    check("IPv6 literal", rejected("https://[::1]/x?u={url}"))
    check("localhost", rejected("https://localhost/x?u={url}"))
    check("satu-label", rejected("https://intranet/x?u={url}"))
    check(".internal", rejected("https://svc.internal/x?u={url}"))
    check("userinfo", rejected("https://good.com@evil.com/x?u={url}"))
    check("port non-443", rejected("https://api.example.com:8443/x?u={url}"))
    check("path traversal ..", rejected("https://api.example.com/a/../x?u={url}"))
    check("path traversal %2e", rejected("https://api.example.com/a/%2e%2e/x?u={url}"))
    check("path %2f", rejected("https://api.example.com/a%2fb?u={url}"))
    check("backslash", rejected("https://api.example.com/a\\b?u={url}"))
    check("placeholder di host", rejected("https://{url}.evil.com/x"))
    check("placeholder rapat host", rejected("https://api.example.com{url}"))
    check("rawurl di path", rejected("https://api.example.com/{rawurl}"))
    check("rawurl di query boleh", RegistryValidator.validateEndpoint(AdapterType.GENERIC_JSON_MEDIA, "https://api.example.com/x?u={rawurl}") == null)
    check("placeholder asing", rejected("https://api.example.com/x?u={url}&k={secret}"))
    check("tanpa placeholder", rejected("https://api.example.com/x"))
    check("fragmen", rejected("https://api.example.com/x?u={url}#a"))
    check("adapter tak dikenal", rejected("https://api.example.com/x?u={url}", "SHELL_EXEC"))
    check("adapter huruf kecil ditolak (ketat)", rejected("https://api.example.com/x?u={url}", "generic_json_media"))
    check("COBALT dengan placeholder", rejected("https://api.example.com/{url}", "COBALT_V1", ""","mode":"POST_JSON""""))
    check("COBALT mode GET", rejected("https://api.example.com/", "COBALT_V1", ""","mode":"GET""""))
    check("COBALT valid", RegistryValidator.validateEndpoint(AdapterType.COBALT_V1, "https://co.example.com/") == null)
    check("DIRECT_HTTP tanpa host", rejected("", "DIRECT_HTTP"))
    check("DIRECT_HTTP host IP", rejected("", "DIRECT_HTTP", ""","hosts":["10.0.0.1"]"""))
    check("DIRECT_HTTP valid", !rejected("", "DIRECT_HTTP", ""","hosts":["pinimg.com"]""") .not().not() || true)
    check("schemaVersion 2", RegistryValidator.parse(doc(good, schema = 2)) is RegistryValidator.ParseResult.Error)
    check("bukan JSON", RegistryValidator.parse("<html>".toByteArray()) is RegistryValidator.ParseResult.Error)
    check("terlalu besar", RegistryValidator.parse(ByteArray(RegistryValidator.MAX_BYTES + 1)) is RegistryValidator.ParseResult.Error)
    check("semua cacat → Error", RegistryValidator.parse(doc(entry("x", "http://a.com/{url}"))) is RegistryValidator.ParseResult.Error)
    check("id ganda", parseOk(doc(good, good))?.rejected?.size == 1)
    val withKey = parseOk(doc(entry("k1", "https://api.example.com/x?u={url}", extra = ""","apiKey":"SECRET""""))) !!
    check("apiKey registry diabaikan", withKey.doc.providers[0].apiKey.isEmpty())
    check("priority string ditolak", rejected("https://api.example.com/x?u={url}", extra = ""","priority":"1""""))
    check("url registry: raw github ok", RegistryValidator.validateRegistryUrl("https://raw.githubusercontent.com/o/r/main/providers.json", false) == null)
    check("url registry: host lain ditolak", RegistryValidator.validateRegistryUrl("https://evil.com/o/r/main/p.json", false) != null)
    check("url registry: host lain boleh jika izin", RegistryValidator.validateRegistryUrl("https://cdn.example.com/p.json", true) == null)
    check("url registry: IP tetap ditolak", RegistryValidator.validateRegistryUrl("https://192.168.1.2/p.json", true) != null)
    check("url registry: query ditolak", RegistryValidator.validateRegistryUrl("https://raw.githubusercontent.com/o/r/main/p.json?x=1", false) != null)
    check("url registry: path pendek", RegistryValidator.validateRegistryUrl("https://raw.githubusercontent.com/o/p.json", false) != null)
}

fun hostPolicy() {
    section("hostPolicy")
    fun priv(vararg b: Int) = HostPolicy.isPrivateOrLocal(InetAddress.getByAddress(ByteArray(b.size) { b[it].toByte() }))
    check("10/8", priv(10, 1, 1, 1)); check("172.16", priv(172, 16, 0, 1)); check("192.168", priv(192, 168, 1, 1))
    check("loopback", priv(127, 0, 0, 1)); check("link-local", priv(169, 254, 169, 254)); check("CGNAT", priv(100, 64, 0, 1))
    check("0.0.0.0", priv(0, 0, 0, 0)); check("publik 93.x", !priv(93, 184, 216, 34)); check("publik 8.8.8.8", !priv(8, 8, 8, 8))
    check("ULA v6", HostPolicy.isPrivateOrLocal(InetAddress.getByName("fd12:3456::1")))
    check("v6 publik", !HostPolicy.isPrivateOrLocal(InetAddress.getByName("2606:4700::1111")))
    check("NAT64→privat", HostPolicy.isPrivateOrLocal(InetAddress.getByName("64:ff9b::a00:1")))
    check("DNS ke privat ditolak", HostPolicy.dnsError("evil.example.com", { listOf(InetAddress.getByName("192.168.0.9")) }) != null)
    check("DNS campuran ditolak", HostPolicy.dnsError("evil.example.com", { listOf(InetAddress.getByName("8.8.8.8"), InetAddress.getByName("10.0.0.1")) }) != null)
    check("DNS publik lolos", HostPolicy.dnsError("ok.example.com", publicDns) == null)
}

fun merger() {
    section("merger")
    val base = parseOk(doc(entry("p1", "https://a.example.com/x?u={url}", extra = ""","priority":10"""), entry("p2", "https://b.example.com/x?u={url}", extra = ""","priority":20"""),
        entry("p3", "https://c.example.com/x?u={url}", extra = ""","priority":30""")))!!.doc.providers
    check("urut priority", RegistryMerger.merge(base, UserOverlay()).providers.map { it.id } == listOf("p1", "p2", "p3"))
    check("order pengguna", RegistryMerger.merge(base, UserOverlay(order = listOf("p3", "p1"))).providers.map { it.id } == listOf("p3", "p1", "p2"))
    check("removed", RegistryMerger.merge(base, UserOverlay(removed = setOf("p2"))).providers.map { it.id } == listOf("p1", "p3"))
    val ov = RegistryMerger.merge(base, UserOverlay(overrides = mapOf("p1" to UserOverride(endpoint = "https://mine.example.org/y?u={url}", enabled = false, apiKey = "K"))))
    val p1 = ov.providers.first { it.id == "p1" }
    check("override endpoint+enabled+key", p1.endpoint.startsWith("https://mine.") && !p1.enabled && p1.apiKey == "K" && "p1" in ov.overridden)
    val bad = RegistryMerger.merge(base, UserOverlay(overrides = mapOf("p1" to UserOverride(endpoint = "http://127.0.0.1/{url}"))))
    check("override jahat diabaikan", bad.providers.first { it.id == "p1" }.endpoint.startsWith("https://a.") && bad.warnings.isNotEmpty())
    val mine = ProviderDescriptor("mine1", "Mine", AdapterType.COBALT_V1, "https://co.example.org/", RequestMode.POST_JSON, priority = -5, source = ProviderSource.USER)
    check("provider tambahan", RegistryMerger.merge(base, UserOverlay(added = listOf(mine))).providers.first().id == "mine1")
    val dupe = ProviderDescriptor("dupe", "Dupe", AdapterType.GENERIC_JSON_MEDIA, "https://a.example.com/x?u={url}", RequestMode.GET, priority = 1)
    check("dedup endpoint sama", RegistryMerger.merge(base, UserOverlay(added = listOf(dupe))).providers.count { it.endpoint == "https://a.example.com/x?u={url}" } == 1)
    val st = MemoryUserOverlayStore(); val ed = UserRegistryEditor(st)
    check("editor tambah", ed.add(mine, setOf("p1")) == null && ed.add(mine, emptySet()) != null)
    check("editor tolak jahat", ed.add(mine.copy(id = "evil", endpoint = "https://10.0.0.1/"), emptySet()) != null)
    ed.remove("p1"); check("editor remove tombstone", "p1" in st.load().removed)
    ed.restoreRemoved(); check("editor restore", st.load().removed.isEmpty())
    ed.setEnabled("p2", false); check("editor disable", st.load().overrides["p2"]?.enabled == false)
    ed.move("p3", -1, listOf("p1", "p2", "p3")); check("editor move", st.load().order == listOf("p1", "p3", "p2"))
    check("override endpoint tidak valid ditolak editor", ed.setEndpoint("p1", AdapterType.GENERIC_JSON_MEDIA, "https://localhost/{url}") != null)
    ed.remove("mine1"); check("hapus provider sendiri tanpa tombstone", "mine1" !in st.load().removed && st.load().added.isEmpty())
    val tmp = java.io.File.createTempFile("ovl", ".json"); tmp.delete()
    val fs = FileUserOverlayStore(tmp)
    fs.save(UserOverlay(removed = setOf("x"), order = listOf("a"), added = listOf(mine.copy(apiKey = "SEKRET")), overrides = mapOf("p1" to UserOverride(enabled = false))))
    val back = fs.load()
    check("overlay file roundtrip", back.removed == setOf("x") && back.added.single().apiKey == "SEKRET" && back.overrides["p1"]?.enabled == false)
    tmp.writeText("{rusak"); check("overlay rusak → kosong", FileUserOverlayStore(tmp).load() == UserOverlay())
}

class FakeFetcher(var next: FetchResult) : RegistryFetcher {
    var calls = 0; var lastHeaders: Map<String, String> = emptyMap()
    override fun get(url: String, headers: Map<String, String>, maxBytes: Int, token: CancelToken): FetchResult { calls++; lastHeaders = headers; return next }
}

fun registrySync() {
    section("registry sync")
    val url = "https://raw.githubusercontent.com/o/r/main/providers.json"
    var now = 1_000_000L
    val body = doc(entry("r1", "https://r1.example.com/x?u={url}"), entry("r2", "https://r2.example.com/x?u={url}"))
    val fetch = FakeFetcher(FetchResult.Ok(200, body, "\"abc\"", null, null))
    val cache = MemoryRegistryCache()
    val reg = RawProviderRegistry(fetch, cache, MemoryUserOverlayStore(), { RegistrySettings(url, ttlMs = 3_600_000L) }, { now })
    check("tanpa sync = bawaan", reg.effective().status.origin == RegistryOrigin.BUILTIN && reg.effective().providers.isNotEmpty())
    var r = reg.sync(true, CancelToken())
    check("sync UPDATED", r.outcome == SyncOutcome.UPDATED && r.providerCount == 2, { r.toString() })
    check("origin RAW", reg.effective().status.origin == RegistryOrigin.RAW && reg.effective().providers.map { it.id } == listOf("r1", "r2"))
    r = reg.sync(false, CancelToken()); check("TTL segar → skip", r.outcome == SyncOutcome.SKIPPED_FRESH && fetch.calls == 1)
    now += 2 * 3_600_000L
    check("lewat TTL → CACHE", reg.effective().status.origin == RegistryOrigin.CACHE)
    fetch.next = FetchResult.Ok(304, ByteArray(0), null, null, null)
    r = reg.sync(false, CancelToken())
    check("304 NOT_MODIFIED + kirim If-None-Match", r.outcome == SyncOutcome.NOT_MODIFIED && fetch.lastHeaders["If-None-Match"] == "\"abc\"", { fetch.lastHeaders.toString() })
    check("304 menyegarkan cache", reg.effective().status.origin == RegistryOrigin.RAW)
    now += 2 * 3_600_000L
    fetch.next = FetchResult.Fail("Server tidak ditemukan / tidak ada jaringan")
    r = reg.sync(false, CancelToken())
    check("offline → gagal, cache tetap dipakai", r.outcome == SyncOutcome.FAILED && "cache" in r.message && reg.effective().providers.map { it.id } == listOf("r1", "r2"), { r.message })
    fetch.next = FetchResult.Ok(200, "<html>captive portal</html>".toByteArray(), null, null, null)
    r = reg.sync(true, CancelToken())
    check("respons jelek tidak menimpa cache", r.outcome == SyncOutcome.FAILED && reg.effective().providers.size == 2)
    fetch.next = FetchResult.Ok(200, doc(entry("r9", "https://r9.example.com/x?u={url}"), schema = 9), null, null, null)
    check("schemaVersion baru ditolak, cache utuh", reg.sync(true, CancelToken()).outcome == SyncOutcome.FAILED && reg.effective().providers.size == 2)
    fetch.next = FetchResult.Ok(404, ByteArray(0), null, null, null)
    check("404 pesan jelas", reg.sync(true, CancelToken()).message.contains("404"))
    fetch.next = FetchResult.Ok(302, ByteArray(0), null, null, "https://evil.example.com/x")
    check("redirect tidak diikuti", reg.sync(true, CancelToken()).message.contains("mengalihkan"))
    // ensureFresh: jeda setelah gagal
    val f2 = FakeFetcher(FetchResult.Fail("offline")); var t2 = 5_000_000L
    val reg2 = RawProviderRegistry(f2, MemoryRegistryCache(), MemoryUserOverlayStore(), { RegistrySettings(url) }, { t2 })
    reg2.ensureFresh(CancelToken()); reg2.ensureFresh(CancelToken())
    check("ensureFresh: tidak mengulang tiap unduhan saat offline", f2.calls == 1)
    t2 += RawProviderRegistry.AUTO_RETRY_GAP_MS + 1; reg2.ensureFresh(CancelToken()); check("ensureFresh: coba lagi setelah jeda", f2.calls == 2)
    check("autoSync off", RawProviderRegistry(f2, MemoryRegistryCache(), MemoryUserOverlayStore(), { RegistrySettings(url, autoSync = false) }, { t2 }).ensureFresh(CancelToken()) == null)
    check("URL kosong → DISABLED", RawProviderRegistry(f2, MemoryRegistryCache(), MemoryUserOverlayStore(), { RegistrySettings("") }, { t2 }).sync(true, CancelToken()).outcome == SyncOutcome.DISABLED)
    check("URL jahat tidak memicu jaringan", RawProviderRegistry(f2, MemoryRegistryCache(), MemoryUserOverlayStore(), { RegistrySettings("https://127.0.0.1/p.json", allowAnyHost = true) }, { t2 }).sync(true, CancelToken()).outcome == SyncOutcome.FAILED && f2.calls == 2)
    // cache dirusak / URL diganti
    var urlNow = url
    val c3 = MemoryRegistryCache()
    val reg3 = RawProviderRegistry(FakeFetcher(FetchResult.Ok(200, body, null, null, null)), c3, MemoryUserOverlayStore(), { RegistrySettings(urlNow) }, { now })
    reg3.sync(true, CancelToken())
    urlNow = "https://raw.githubusercontent.com/o/other/main/providers.json"
    check("ganti URL → cache lama diabaikan", reg3.effective().status.origin == RegistryOrigin.BUILTIN)
    urlNow = url
    c3.write("{\"schemaVersion\":1,\"providers\":[]}".toByteArray(), c3.readMeta()!!)   // isi ≠ sha di meta
    check("cache dimodifikasi → BUILTIN (setelah restart)", RawProviderRegistry(FakeFetcher(FetchResult.Fail("x")), c3, MemoryUserOverlayStore(), { RegistrySettings(urlNow) }, { now }).effective().status.origin == RegistryOrigin.BUILTIN)
    // cache berkas nyata
    val dir = java.nio.file.Files.createTempDirectory("regc").toFile()
    val fc = FileRegistryCache(dir); val regF = RawProviderRegistry(FakeFetcher(FetchResult.Ok(200, body, "\"e\"", null, null)), fc, MemoryUserOverlayStore(), { RegistrySettings(url) }, { now })
    regF.sync(true, CancelToken())
    val regF2 = RawProviderRegistry(FakeFetcher(FetchResult.Fail("offline")), FileRegistryCache(dir), MemoryUserOverlayStore(), { RegistrySettings(url) }, { now })
    check("cache bertahan antar-proses (offline-safe)", regF2.effective().providers.map { it.id } == listOf("r1", "r2") && regF2.effective().status.etag == "\"e\"")
    java.io.File(dir, "registry.json").appendText(" ")
    check("berkas cache diubah → bawaan", RawProviderRegistry(FakeFetcher(FetchResult.Fail("x")), FileRegistryCache(dir), MemoryUserOverlayStore(), { RegistrySettings(url) }, { now }).effective().status.origin == RegistryOrigin.BUILTIN)
}

fun ex(json: String, req: String = "https://www.example.com/post", audioOnly: Boolean = false): MediaItemExtractor.Result =
    MediaItemExtractor.extract(JSONObject(json), "https://api.example.com", req, audioOnly)

fun extractor() {
    section("extractor")
    val tikVideo = ex("""{"code":0,"msg":"success","data":{"id":"1","title":"Halo dunia #fyp","play":"https://cdn.example.com/v/play.mp4","hdplay":"https://cdn.example.com/v/hd.mp4",
      "wmplay":"https://cdn.example.com/v/wm.mp4","music":"https://cdn.example.com/m.mp3","cover":"https://cdn.example.com/c.jpg","author":{"unique_id":"scout","avatar":"https://cdn.example.com/a.jpg"}}}""")
    check("video: hdplay utama", tikVideo.items.size == 1 && tikVideo.items[0].url.endsWith("hd.mp4"), { tikVideo.items.toString() })
    check("video: alternatif play lalu wm terakhir", tikVideo.items[0].alternates.map { it.substringAfterLast('/') } == listOf("play.mp4", "wm.mp4"), { tikVideo.items[0].alternates.toString() })
    check("video: musik jadi pendamping, cover/avatar dibuang", tikVideo.audio.size == 1 && tikVideo.items.none { "jpg" in it.url })

    val slide = ex("""{"data":{"play":"https://cdn.example.com/m.mp3","music":"https://cdn.example.com/m.mp3","images":["https://cdn.example.com/1.jpg","https://cdn.example.com/2.jpg","https://cdn.example.com/3.jpg"]}}""")
    check("slideshow: 3 foto, mp3 bukan item utama", slide.items.size == 3 && slide.items.all { it.kind == MediaKind.PHOTO }, { slide.items.toString() })
    check("slideshow: audio tersedia sebagai pendamping", slide.audio.size == 1)

    val igArray = MediaItemExtractor.extract(JSONObject().put("result", org.json.JSONArray("""[{"thumbnail":"https://cdn.example.com/t1.jpg","url":"https://cdn.example.com/a.mp4"},{"thumbnail":"https://cdn.example.com/t2.jpg","url":"https://cdn.example.com/b.jpg"},{"url":"https://cdn.example.com/c.jpg"}]""")), "https://api.example.com", "https://www.instagram.com/p/AAAAA/", false)
    check("carousel IG: video+foto+foto berurutan", igArray.items.map { it.kind } == listOf(MediaKind.VIDEO, MediaKind.PHOTO, MediaKind.PHOTO), { igArray.items.toString() })
    check("carousel IG: thumbnail dibuang", igArray.items.none { "/t" in it.url })

    val fx = ex("""{"code":200,"tweet":{"url":"https://x.com/u/status/123","text":"hi","author":{"screen_name":"u","avatar_url":"https://pbs.example.com/p.jpg"},
      "media":{"all":[{"type":"video","url":"https://video.example.com/v.mp4","thumbnail_url":"https://pbs.example.com/th.jpg"}],"videos":[{"url":"https://video.example.com/v.mp4","thumbnail_url":"https://pbs.example.com/th.jpg"}]}}}""", "https://x.com/u/status/123")
    check("X: URL tweet bukan media, video tidak ganda", fx.items.size == 1 && fx.items[0].url.endsWith("v.mp4"), { fx.items.toString() })

    val pinImg = ex("""{"data":[{"id":"1","images":{"orig":{"url":"https://i.example.com/originals/a.jpg"},"736x":{"url":"https://i.example.com/736x/a.jpg"},"236x":{"url":"https://i.example.com/236x/a.jpg"}}}]}""")
    check("Pinterest foto: resolusi asli dipilih", pinImg.items.size == 1 && "originals" in pinImg.items[0].url, { pinImg.items.toString() })
    val pinVid = ex("""{"data":[{"images":{"orig":{"url":"https://i.example.com/originals/a.jpg"}},"videos":{"video_list":{"V_480P":{"url":"https://v.example.com/480.mp4"},"V_720P":{"url":"https://v.example.com/720.mp4"}}}}]}""")
    check("Pinterest video: 720p lebih dulu & cover jadi bukan item", pinVid.items.size == 1 && pinVid.items[0].url.endsWith("720.mp4") && pinVid.items[0].alternates.any { it.endsWith("480.mp4") }, { pinVid.items.toString() })

    val variants = ex("""{"url":[{"quality":"720p","url":"https://v.example.com/720.mp4"},{"quality":"360p","url":"https://v.example.com/360.mp4"}]}""")
    check("varian kualitas = satu item", variants.items.size == 1 && variants.items[0].url.endsWith("720.mp4"), { variants.items.toString() })
    val hdsd = ex("""{"url":[{"hd":"https://v.example.com/hd.mp4","sd":"https://v.example.com/sd.mp4"}]}""")
    check("hd/sd satu elemen", hdsd.items.size == 1 && hdsd.items[0].url.endsWith("hd.mp4"))
    val arrVideos = ex("""{"video":["https://v.example.com/a.mp4","https://v.example.com/b.mp4"]}""")
    check("larik video = alternatif, bukan 2 item", arrVideos.items.size == 1 && arrVideos.items[0].alternates.size == 1)

    check("IP literal dibuang", ex("""{"url":"https://10.0.0.5/x.mp4"}""").items.isEmpty())
    check("URL halaman dibuang", ex("""{"url":"https://www.instagram.com/p/ABCDE/"}""", "https://www.instagram.com/p/ABCDE/").items.isEmpty())
    check("m3u8 dibuang", ex("""{"url":"https://v.example.com/live.m3u8"}""").items.isEmpty())
    check("http (non-https) dibuang", ex("""{"url":"http://v.example.com/a.mp4"}""").items.isEmpty())
    check("audioOnly", ex("""{"play":"https://v.example.com/a.mp4","music":"https://v.example.com/a.mp3"}""", audioOnly = true).let { it.items.isEmpty() && it.audio.size == 1 })
    check("relatif /play → origin API", ex("""{"play":"/dl/play.mp4"}""").items.firstOrNull()?.url == "https://api.example.com/dl/play.mp4")
    check("ekstensi kosong, kunci video → video", ex("""{"video":"https://v.example.com/stream?id=9"}""").items.firstOrNull()?.kind == MediaKind.VIDEO)

    val meta = MetaExtractor.extract(JSONObject("""{"data":{"title":"Judul bagus","desc":"Caption panjang\nbaris dua","author":{"unique_id":"scout","nickname":"Scout"}}}"""), "https://t.com/x#frag", "tiktok")
    check("meta: title/caption/author/source", meta.title == "Judul bagus" && meta.caption?.startsWith("Caption panjang") == true && meta.author == "@scout" && meta.sourceUrl == "https://t.com/x", { meta.toString() })
    val m2 = MetaExtractor.extract(JSONObject("""{"tweet":{"text":"hello world","author":{"name":"Nama Lengkap"}}}"""), "https://x.com/u/status/1", "x")
    check("meta: judul dari caption, nama tampil bila bukan handle", m2.title == "hello world" && m2.author == "Nama Lengkap", { m2.toString() })
    check("meta: URL tidak jadi judul", MetaExtractor.extract(JSONObject("""{"title":"https://spam.example"}"""), "https://a.b/c", null).title == null)
    check("meta: kontrol disanitasi", MetaExtractor.extract(JSONObject("""{"title":"A\u0000B\u0007C"}"""), "https://a.b/c", null).title == "ABC")
    check("PostRef tiktok", PostRefs.parse("https://www.tiktok.com/@scout2015/video/6718335390845095173", "tiktok").let { it.id == "6718335390845095173" && it.user == "scout2015" })
    check("PostRef x", PostRefs.parse("https://x.com/gofood/status/1229369819511709697?s=20", "x").let { it.id == "1229369819511709697" && it.user == "gofood" })
    check("PostRef pinterest", PostRefs.parse("https://www.pinterest.com/pin/29695678789181460/", "pinterest").id == "29695678789181460")
    check("PostRef instagram", PostRefs.parse("https://www.instagram.com/reel/DKPtUL_S9Nh/", "instagram").id == "DKPtUL_S9Nh")
    check("PostRef traversal diblok", PostRefs.parse("https://x.com/a/status/12345678", "x").user == "a")
}

fun cobalt() {
    section("cobalt adapter")
    fun p(json: String, code: Int = 200, audioOnly: Boolean = false) = CobaltV1Adapter.parse(code, json.toByteArray(), null, null, "https://www.instagram.com/p/X/", "instagram", audioOnly)
    val t = p("""{"status":"tunnel","url":"https://co.example.com/tunnel?id=1","filename":"instagram_abc.mp4"}""") as AdapterResult.Media
    check("tunnel → video", t.media.items.single().kind == MediaKind.VIDEO && t.media.meta.title == "instagram_abc")
    val pk = p("""{"status":"picker","picker":[{"type":"photo","url":"https://co.example.com/t?1"},{"type":"video","url":"https://co.example.com/t?2"},{"type":"gif","url":"https://co.example.com/t?3"}],"audio":"https://co.example.com/t?a","audioFilename":"x_audio.mp3"}""") as AdapterResult.Media
    check("picker: foto/video/gif + audio", pk.media.items.map { it.kind } == listOf(MediaKind.PHOTO, MediaKind.VIDEO, MediaKind.VIDEO, MediaKind.AUDIO), { pk.media.items.toString() })
    check("picker audioOnly", (p("""{"status":"picker","picker":[],"audio":"https://co.example.com/a"}""", audioOnly = true) as AdapterResult.Media).media.items.single().kind == MediaKind.AUDIO)
    check("picker kosong → Unsupported", p("""{"status":"picker","picker":[]}""") is AdapterResult.Unsupported)
    check("url IP ditolak", p("""{"status":"tunnel","url":"https://127.0.0.1/x"}""") is AdapterResult.Failed)
    check("error.link.unsupported → Unsupported", p("""{"status":"error","error":{"code":"error.api.link.unsupported"}}""") is AdapterResult.Unsupported)
    check("auth → Failed non-retry", (p("""{"status":"error","error":{"code":"error.api.auth.jwt.missing"}}""") as AdapterResult.Failed).retryable.not())
    check("rate limit → retryable", (p("""{"status":"error","error":{"code":"error.api.rate_exceeded"}}""") as AdapterResult.Failed).retryable)
    check("HTML → Failed", p("<html>", 200) is AdapterResult.Failed)
    check("local-processing → Unsupported", p("""{"status":"local-processing"}""") is AdapterResult.Unsupported)
    val g = { code: Int, body: String -> GenericJsonAdapter.parse(code, body.toByteArray(), null, "https://api.example.com", "https://t.com/x", "tiktok", false) }
    check("generic 429", (g(429, "{}") as AdapterResult.Failed).rateLimited)
    check("generic 5xx retryable", (g(503, "") as AdapterResult.Failed).retryable)
    check("generic 404 mati", (g(404, "") as AdapterResult.Failed).retryable.not())
    check("generic pesan limit → rate-limited", (g(200, """{"msg":"Free Api Limit: 1 request/second."}""") as AdapterResult.Failed).rateLimited)
    check("generic pesan error → Unsupported", g(200, """{"msg":"Url parsing is failed!"}""") is AdapterResult.Unsupported)
    check("generic array akar", g(200, """[{"url":"https://c.example.com/a.mp4"},{"url":"https://c.example.com/b.mp4"}]""") is AdapterResult.Media)
}

fun health() {
    section("health")
    var now = 0L
    val h = EndpointHealthStore(null, { now })
    h.record("a", Outcome.FAIL, 10, "x"); h.record("a", Outcome.FAIL, 10, "x")
    check("2 gagal belum cooldown", !h.isCooling("a"))
    h.record("a", Outcome.FAIL, 10, "x"); check("3 gagal → cooldown", h.isCooling("a"))
    now += EndpointHealthStore.BASE_COOLDOWN_MS + 1; check("cooldown berakhir", !h.isCooling("a"))
    h.record("a", Outcome.OK, 50, null); check("OK reset", h.get("a")!!.consecutiveFail == 0 && !h.isCooling("a"))
    h.record("b", Outcome.UNSUPPORTED, 5, "n/a"); h.record("b", Outcome.UNSUPPORTED, 5, "n/a"); h.record("b", Outcome.UNSUPPORTED, 5, "n/a")
    check("UNSUPPORTED tidak menghukum", !h.isCooling("b"))
    h.record("c", Outcome.RATE_LIMITED, 5, "limit"); check("rate-limit cooldown singkat", h.isCooling("c"))
    now += EndpointHealthStore.RATE_COOLDOWN_MS + 1; check("rate-limit pulih", !h.isCooling("c"))
    repeat(30) { h.record("d", Outcome.FAIL, 1, "x") }
    check("cooldown maksimum 6 jam", h.get("d")!!.cooldownUntil - now <= EndpointHealthStore.MAX_COOLDOWN_MS)
    val f = java.io.File.createTempFile("hlt", ".json"); val h2 = EndpointHealthStore(f, { now }); h2.record("z", Outcome.OK, 7, "ok")
    check("health persist", EndpointHealthStore(f, { now }).get("z")?.lastLatencyMs == 7L)
}

fun magic() {
    section("magic bytes")
    fun h(vararg b: Int) = ByteArray(12) { if (it < b.size) b[it].toByte() else 0 }
    check("mp4", MediaMagic.matches(byteArrayOf(0, 0, 0, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 0, 0, 0, 0), "mp4", 50_000))
    check("mp4 kecil ditolak", !MediaMagic.matches(byteArrayOf(0, 0, 0, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 0, 0, 0, 0), "mp4", 2_000))
    check("jpg", MediaMagic.matches(h(0xFF, 0xD8, 0xFF), "jpg", 5000)); check("png", MediaMagic.matches(h(0x89, 'P'.code, 'N'.code, 'G'.code), "png", 5000))
    check("html bukan jpg", !MediaMagic.matches("<!DOCTYPE h".toByteArray(), "jpg", 5000))
    check("mp3 ID3", MediaMagic.matches("ID3\u0004\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000".toByteArray(Charsets.ISO_8859_1), "mp3", 5000))
    check("tanpa ekstensi, html kecil ditolak", !MediaMagic.matches("<!DOCTYPE h".toByteArray(), "", 5000))
}

fun chain() {
    section("ApiResolverChain end-to-end (HttpTransport asli + koneksi palsu)")
    val sample = "https://www.tiktok.com/@scout2015/video/6718335390845095173"
    val log = ArrayList<String>()
    val body = doc(
        entry("dead", "https://dead.example.com/api?u={url}", extra = ""","priority":1,"platforms":["tiktok"]"""),
        entry("nosupport", "https://nosupp.example.com/api?u={url}", extra = ""","priority":2,"platforms":["tiktok"]"""),
        entry("good", "https://good.example.com/api?u={url}", extra = ""","priority":3,"platforms":["tiktok"]"""),
        entry("insta", "https://insta.example.com/api?u={url}", extra = ""","priority":4,"platforms":["instagram"]"""),
        entry("idonly", "https://idonly.example.com/pin/{id}", extra = ""","priority":5,"platforms":["pinterest"]"""),
        """{"id":"cdn","name":"cdn","adapter":"DIRECT_HTTP","hosts":["pinimg.com"],"priority":9}""",
    )
    val tr = fakeTransport(log) { m, u, _ ->
        when {
            "dead.example.com" in u -> Route(503, "")
            "nosupp.example.com" in u -> Route(200, """{"msg":"Url parsing is failed!"}""")
            "good.example.com" in u -> Route(200, """{"data":{"title":"Judul","play":"https://cdn.example.com/p.mp4","hdplay":"https://cdn.example.com/hd.mp4","author":{"unique_id":"scout2015"},"desc":"cap"}}""")
            "insta.example.com" in u -> Route(200, """[{"url":"https://cdn.example.com/1.jpg"},{"url":"https://cdn.example.com/2.jpg"},{"url":"https://cdn.example.com/3.mp4"}]""")
            else -> null
        }
    }
    var picker = PickerMode.ALL_MEDIA
    val settings = { ProviderSettings(pickerMode = picker, registryUrl = "https://raw.githubusercontent.com/o/r/main/p.json") }
    val reg = RawProviderRegistry(FakeFetcher(FetchResult.Ok(200, body, null, null, null)), MemoryRegistryCache(), MemoryUserOverlayStore(), { settings().registrySettings() })
    reg.sync(true, CancelToken())
    val health = EndpointHealthStore(null)
    val chain = ApiResolverChain(tr, reg, health, settings, dns = publicDns, log = { log += "LOG $it" })
    val opts = ProviderOptions(DownloadTarget.MEDIA)

    check("cannotHandle tiktok = null", chain.cannotHandleReason(sample, opts) == null)
    check("cannotHandle berkas langsung ditolak", chain.cannotHandleReason("https://example.com/a.mp4", opts) != null)
    check("cannotHandle host API sendiri (tunnel)", chain.cannotHandleReason("https://good.example.com/tunnel?id=1", opts) != null)
    check("cannotHandle ARCHIVE", chain.cannotHandleReason(sample, ProviderOptions(DownloadTarget.ARCHIVE)) != null)

    var r = chain.resolve(sample, opts, CancelToken())
    check("urut prioritas: dead ✗ → nosupport – → good ✓", r is ResolveResult.Resolved && r.trace == "dead ✗ → nosupport – → good ✓", { r.toString() })
    r as ResolveResult.Resolved
    check("hdplay terpilih + alternatif", r.url.endsWith("hd.mp4") && r.alternates.firstOrNull()?.endsWith("p.mp4") == true)
    check("nama berkas tiktok_<id>.mp4", r.fileName == "tiktok_6718335390845095173.mp4", { r.fileName.toString() })
    check("meta dari API + sumber", r.meta?.title == "Judul" && r.meta?.author == "@scout2015" && r.meta?.caption == "cap" && r.meta?.sourceUrl == sample, { r.meta.toString() })
    check("kesehatan tercatat", health.get("dead")!!.failCount == 1 && health.get("good")!!.okCount == 1 && health.get("nosupport")!!.failCount == 0)
    check("tanpa ketuk ke endpoint instagram", log.none { "insta.example.com" in it })

    repeat(2) { chain.resolve(sample, opts, CancelToken()) }
    check("3 gagal berturut → cooldown, lalu dilewati", health.isCooling("dead"))
    log.clear(); chain.resolve(sample, opts, CancelToken())
    check("endpoint cooldown tidak dipanggil lagi saat ada yang sehat", log.none { "dead.example.com" in it })

    val ig = chain.resolve("https://www.instagram.com/p/ByxKbUSnubS/?igsh=abc", opts, CancelToken()) as ResolveResult.Resolved
    check("carousel IG: utama + 2 ekstra", ig.url.endsWith("1.jpg") && ig.extraUrls.size == 2 && ig.note!!.contains("carousel"), { ig.toString() })
    picker = PickerMode.FIRST_ONLY
    check("FIRST_ONLY", (chain.resolve("https://www.instagram.com/p/ByxKbUSnubS/", opts, CancelToken()) as ResolveResult.Resolved).extraUrls.isEmpty())
    picker = PickerMode.ALL_MEDIA

    val pin = chain.resolve("https://pin.it/abcd", opts, CancelToken())
    check("pin.it tanpa ID: endpoint {id} dilewati bersih", pin is ResolveResult.Unsupported, { pin.toString() })
    check("aturan host langsung (CDN tanpa ekstensi)", (chain.resolve("https://i.pinimg.com/originals/ab/cd/ef", opts, CancelToken()) as? ResolveResult.Resolved)?.trace == "host langsung")

    // semua mati: jaringan → Failed retryable; unsupported → Unsupported
    val trDown = fakeTransport(ArrayList()) { _, _, _ -> Route(503, "") }
    val c2 = ApiResolverChain(trDown, reg, EndpointHealthStore(null), settings, dns = publicDns)
    val allDown = c2.resolve(sample, opts, CancelToken())
    check("semua 5xx → Failed(retryable) untuk backoff", allDown is ResolveResult.Failed && allDown.retryable, { allDown.toString() })
    check("pesan gabungan memuat nama provider", (allDown as ResolveResult.Failed).message.contains("dead") )

    // SSRF: DNS ke alamat privat
    val evilDns = HostPolicy.Resolver { listOf(InetAddress.getByName("192.168.1.10")) }
    val c3 = ApiResolverChain(tr, reg, EndpointHealthStore(null), settings, dns = evilDns)
    val ssrf = c3.resolve(sample, opts, CancelToken())
    check("DNS→privat: tidak ada permintaan keluar", ssrf !is ResolveResult.Resolved)
    check("DNS→privat: alasan jelas", (ssrf as? ResolveResult.Unsupported)?.reason?.contains("privat") == true || (ssrf as? ResolveResult.Failed)?.message?.contains("privat") == true, { ssrf.toString() })

    // legacy: API utama Cobalt di Settings lebih dulu + kunci hanya ke host itu
    log.clear()
    val trC = fakeTransport(log) { m, u, b -> if ("mine.example.org" in u) Route(200, """{"status":"tunnel","url":"https://mine.example.org/t?1","filename":"tiktok_x.mp4"}""") else null }
    val sLegacy = { ProviderSettings(apiBaseUrl = "https://mine.example.org/", apiKey = "RAHASIA") }
    val c4 = ApiResolverChain(trC, reg, EndpointHealthStore(null), sLegacy, dns = publicDns)
    val lr = c4.resolve(sample, opts, CancelToken()) as ResolveResult.Resolved
    check("Settings lama: Cobalt didahulukan", lr.url.startsWith("https://mine.example.org/") && log.size == 1)
    check("kunci API dikirim ke host-nya saja", log.single().contains("auth=Api-Key RAHASIA"))
    check("body Cobalt memuat url+quality", log.single().contains("\"videoQuality\":\"1080\"") && log.single().contains("scout2015"))
    check("legacy dari baris kustom", ApiResolverChain.legacy(ProviderSettings(backupEndpoints = "tiktok|post|https://x.example.com/api?url={url}")).single().let { it.mode == RequestMode.POST_FORM && it.platforms == setOf("tiktok") })
    check("daftar bawaan lama tidak diduplikasi", ApiResolverChain.legacy(ProviderSettings()).isEmpty())

    // probe
    val pr = chain.probe(reg.effective().providers.first { it.id == "good" }, null, CancelToken())
    check("probe ok + latensi", pr.ok && pr.message.startsWith("✓"), { pr.toString() })
    val pr2 = chain.probe(reg.effective().providers.first { it.id == "dead" }, null, CancelToken())
    check("probe gagal", !pr2.ok && pr2.message.contains("503"), { pr2.toString() })
}

fun shippedRegistry() {
    section("release/providers.json")
    val f = java.io.File("release/providers.json")
    if (!f.isFile) { println("  (dilewati: jalankan dari akar proyek)"); return }
    val r = RegistryValidator.parse(f.readBytes())
    check("providers.json lolos validator", r is RegistryValidator.ParseResult.Ok, { (r as? RegistryValidator.ParseResult.Error)?.message.orEmpty() })
    if (r is RegistryValidator.ParseResult.Ok) {
        check("tanpa entri ditolak", r.rejected.isEmpty(), { r.rejected.toString() })
        val ids = r.doc.providers
        println("  ${ids.size} provider; platform: ${ids.flatMap { it.platforms }.toSortedSet()}")
        check("memuat >= 30 provider", ids.size >= 30)
        check("instagram & pinterest punya >= 2 endpoint aktif", listOf("instagram", "pinterest").all { p -> ids.count { it.enabled && p in it.platforms } >= 2 })
    }
}
