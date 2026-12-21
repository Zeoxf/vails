package com.vails.core.downloader.registry

import com.vails.contract.SecurityUtils
import com.vails.core.downloader.CancelToken
import com.vails.core.downloader.exec.HttpTransport

/** Pengaturan registry (dari Settings). [url] kosong = registry Raw dimatikan → hanya bawaan. */
data class RegistrySettings(
    val url: String = "",
    val ttlMs: Long = DEFAULT_TTL_MS,
    val autoSync: Boolean = true,
    val allowAnyHost: Boolean = false,
) {
    companion object { const val DEFAULT_TTL_MS = 6 * 3_600_000L }
}

sealed class FetchResult {
    class Ok(val code: Int, val body: ByteArray, val etag: String?, val lastModified: String?, val location: String?) : FetchResult()
    class Fail(val message: String) : FetchResult()
    object Interrupted : FetchResult()
}

/** Abstraksi jaringan agar sinkronisasi bisa diuji tanpa internet. */
fun interface RegistryFetcher {
    fun get(url: String, headers: Map<String, String>, maxBytes: Int, token: CancelToken): FetchResult
}

class TransportRegistryFetcher(private val transport: HttpTransport, private val dns: HostPolicy.Resolver = HostPolicy.SYSTEM) : RegistryFetcher {
    override fun get(url: String, headers: Map<String, String>, maxBytes: Int, token: CancelToken): FetchResult {
        val host = runCatching { java.net.URI(url).host }.getOrNull().orEmpty()
        HostPolicy.dnsError(host, dns)?.let { return FetchResult.Fail(it) }
        return when (val r = transport.request("GET", url, null, headers, maxBytes, token)) {
            is HttpTransport.HttpResponse.Ok -> FetchResult.Ok(r.code, r.body, r.etag, r.lastModified, r.location)
            is HttpTransport.HttpResponse.Retry -> FetchResult.Fail(r.message)
            is HttpTransport.HttpResponse.Fatal -> FetchResult.Fail(r.message)
            HttpTransport.HttpResponse.Interrupted -> FetchResult.Interrupted
        }
    }
}

enum class RegistryOrigin(val label: String) {
    RAW("Raw (segar)"), CACHE("Cache lokal"), BUILTIN("Bawaan minimal")
}

data class RegistryStatus(
    val origin: RegistryOrigin,
    val providerCount: Int,
    val fetchedAt: Long?,
    val etag: String?,
    val sourceUrl: String?,
    val lastError: String?,
    val rejected: List<String>,
)

enum class SyncOutcome { UPDATED, NOT_MODIFIED, SKIPPED_FRESH, DISABLED, FAILED, INTERRUPTED }

data class SyncReport(val outcome: SyncOutcome, val message: String, val providerCount: Int = 0, val rejected: List<String> = emptyList(), val tookMs: Long = 0L) {
    val ok: Boolean get() = outcome == SyncOutcome.UPDATED || outcome == SyncOutcome.NOT_MODIFIED || outcome == SyncOutcome.SKIPPED_FRESH
}

class EffectiveRegistry(val status: RegistryStatus, val providers: List<ProviderDescriptor>, val overridden: Set<String>, val warnings: List<String>, val removedCount: Int)

/**
 * Registry provider berlapis (tidak pernah melempar dan tidak pernah menyentuh jaringan di [effective]):
 *   1. Raw GitHub (ETag/TTL) → 2. cache lokal (offline-safe, diverifikasi SHA-256) → 3. bawaan minimal.
 * Lapisan pengguna ([UserOverlayStore]) diterapkan di atas hasilnya.
 */
class RawProviderRegistry(
    private val fetcher: RegistryFetcher,
    private val cache: RegistryCacheStore,
    private val overlay: UserOverlayStore,
    private val settings: () -> RegistrySettings,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val builtIn: List<ProviderDescriptor> = BuiltInProviders.list,
    private val log: (String) -> Unit = {},
) {
    private class Parsed(val sha: String, val ok: RegistryValidator.ParseResult.Ok?)

    private var memo: Parsed? = null

    @Volatile private var lastAttemptAt = 0L

    // ------------------------------------------------------------------ baca (offline)

    private class Base(val origin: RegistryOrigin, val list: List<ProviderDescriptor>, val meta: CacheMeta?, val rejected: List<String>)

    @Synchronized
    private fun base(): Base {
        val s = settings()
        val url = s.url.trim()
        if (url.isNotEmpty() && RegistryValidator.validateRegistryUrl(url, s.allowAnyHost) == null) {
            val meta = cache.readMeta()
            if (meta != null && meta.sourceUrl == url && meta.sha256.isNotEmpty()) {
                val parsed = memo?.takeIf { it.sha == meta.sha256 } ?: cache.readBody()?.let { body ->
                    val sha = SecurityUtils.sha256Hex(body)
                    Parsed(sha, RegistryValidator.parse(body, ProviderSource.RAW) as? RegistryValidator.ParseResult.Ok)
                }?.also { memo = it }
                val ok = parsed?.ok
                if (ok != null) {
                    val fresh = clock() - meta.fetchedAt <= s.ttlMs
                    return Base(if (fresh) RegistryOrigin.RAW else RegistryOrigin.CACHE, ok.doc.providers, meta, ok.rejected.map { it.toString() })
                }
            }
        }
        return Base(RegistryOrigin.BUILTIN, builtIn, cache.readMeta()?.takeIf { it.sourceUrl == url }, emptyList())
    }

    fun effective(): EffectiveRegistry {
        val b = base()
        val o = overlay.load()
        val m = RegistryMerger.merge(b.list, o)
        val status = RegistryStatus(b.origin, b.list.size, b.meta?.fetchedAt?.takeIf { b.origin != RegistryOrigin.BUILTIN }, b.meta?.etag, b.meta?.sourceUrl, b.meta?.lastError, b.rejected)
        return EffectiveRegistry(status, m.providers, m.overridden, m.warnings, o.removed.size)
    }

    // ------------------------------------------------------------------ sinkron (jaringan)

    /** Sinkron bila TTL habis dan sudah lewat jeda sejak percobaan gagal terakhir. Dipanggil resolver; tidak pernah melempar. */
    fun ensureFresh(token: CancelToken): SyncReport? {
        val s = settings()
        if (!s.autoSync || s.url.isBlank()) return null
        if (clock() - lastAttemptAt < AUTO_RETRY_GAP_MS) return null
        return sync(force = false, token = token)
    }

    fun sync(force: Boolean, token: CancelToken): SyncReport {
        val start = clock()
        fun done(r: SyncReport) = r.copy(tookMs = clock() - start).also { log("registry sync: ${it.outcome} — ${it.message}") }
        val s = settings()
        val url = s.url.trim()
        if (url.isEmpty()) return done(SyncReport(SyncOutcome.DISABLED, "URL registry belum diatur — memakai daftar bawaan"))
        RegistryValidator.validateRegistryUrl(url, s.allowAnyHost)?.let { return done(SyncReport(SyncOutcome.FAILED, "URL registry ditolak: $it")) }

        val meta = cache.readMeta()?.takeIf { it.sourceUrl == url }
        val body = if (meta != null) cache.readBody() else null
        if (!force && meta != null && body != null && clock() - meta.fetchedAt <= s.ttlMs) {
            return done(SyncReport(SyncOutcome.SKIPPED_FRESH, "cache masih segar", base().list.size))
        }
        lastAttemptAt = clock()

        val headers = linkedMapOf("Accept" to "application/json, text/plain", "User-Agent" to HttpTransport.USER_AGENT, "Cache-Control" to "no-cache")
        if (body != null && meta != null) {
            meta.etag?.let { headers["If-None-Match"] = it } ?: meta.lastModified?.let { headers["If-Modified-Since"] = it }
        }
        fun noteFailure(msg: String): SyncReport {
            val m = meta ?: CacheMeta(url, null, null, 0L, "")
            runCatching { cache.writeMeta(m.copy(lastAttemptAt = clock(), lastError = msg)) }
            return done(SyncReport(SyncOutcome.FAILED, msg + fallbackNote()))
        }

        return when (val r = fetcher.get(url, headers, RegistryValidator.MAX_BYTES, token)) {
            FetchResult.Interrupted -> done(SyncReport(SyncOutcome.INTERRUPTED, "dibatalkan"))
            is FetchResult.Fail -> noteFailure(r.message)
            is FetchResult.Ok -> when {
                r.code == 304 && meta != null && body != null -> {
                    cache.writeMeta(meta.copy(fetchedAt = clock(), lastAttemptAt = clock(), lastError = null))
                    done(SyncReport(SyncOutcome.NOT_MODIFIED, "tidak berubah (304)", base().list.size))
                }
                r.code in 300..399 -> noteFailure("registry mengalihkan (HTTP ${r.code}) — perbarui URL ke alamat raw.githubusercontent.com yang final")
                r.code == 404 -> noteFailure("HTTP 404 — periksa pemilik/repo/branch/nama berkas (repo privat juga menjawab 404)")
                r.code != 200 -> noteFailure("server menjawab HTTP ${r.code}")
                else -> when (val p = RegistryValidator.parse(r.body, ProviderSource.RAW)) {
                    is RegistryValidator.ParseResult.Error -> noteFailure("registry ditolak: ${p.message}")
                    is RegistryValidator.ParseResult.Ok -> {
                        val sha = SecurityUtils.sha256Hex(r.body)
                        try {
                            cache.write(r.body, CacheMeta(url, r.etag, r.lastModified, clock(), sha, clock(), null))
                        } catch (e: Exception) {
                            return noteFailure("gagal menyimpan cache: ${e.message}")
                        }
                        synchronized(this) { memo = Parsed(sha, p) }
                        val rej = p.rejected.map { it.toString() }
                        done(SyncReport(SyncOutcome.UPDATED, "${p.doc.providers.size} provider" + if (rej.isNotEmpty()) ", ${rej.size} ditolak" else "", p.doc.providers.size, rej))
                    }
                }
            }
        }
    }

    private fun fallbackNote(): String = when (base().origin) {
        RegistryOrigin.CACHE, RegistryOrigin.RAW -> " — memakai cache lokal"
        RegistryOrigin.BUILTIN -> " — memakai daftar bawaan"
    }

    fun clearCache() { cache.clear(); synchronized(this) { memo = null }; lastAttemptAt = 0L }

    companion object {
        const val AUTO_RETRY_GAP_MS = 10 * 60_000L
    }
}
