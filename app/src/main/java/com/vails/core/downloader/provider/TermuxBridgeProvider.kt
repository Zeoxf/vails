package com.vails.core.downloader.provider

import com.vails.contract.BridgeJob
import com.vails.contract.BridgeJobType
import com.vails.contract.BridgeState
import com.vails.contract.StatusResult
import com.vails.contract.SubmitResult
import com.vails.contract.TermuxBridge
import com.vails.core.downloader.CancelToken
import com.vails.core.downloader.DownloadEntry
import com.vails.core.downloader.DownloadLimits
import com.vails.core.downloader.DownloadTarget
import com.vails.core.downloader.FetchedFile
import com.vails.core.downloader.UrlClassifier
import com.vails.core.downloader.UrlKind
import com.vails.core.downloader.UrlRules
import com.vails.core.downloader.engine.FetchContext
import com.vails.core.downloader.engine.FetchOutcome
import java.io.File
import java.io.IOException

/**
 * OPSIONAL. Tautan halaman media diserahkan ke worker Termux lewat job `fetch.media` (lihat docs/BRIDGE.md):
 * URL ditulis ke inbox/<jobId>/in/url.txt, hasil dibaca dari outbox/<jobId>/ lalu disalin ke .part.
 * Tanpa Termux, provider ini hanya melaporkan "belum siap"; provider lain tetap jalan.
 */
class TermuxBridgeProvider(
    private val bridge: () -> TermuxBridge,
    /** Toggle manual pengguna (Settings). false = provider tidak pernah dicoba & tidak menyentuh folder bridge. */
    private val enabled: () -> Boolean = { true },
    /** Petunjuk tambahan bila folder tidak bisa dipakai (mis. izin Akses semua file belum diberikan). */
    private val unavailableHint: () -> String? = { null },
    private val pollMs: Long = 1_500L,
    private val maxWaitMs: Long = 10 * 60 * 1000L,
    /** Batas menunggu worker PERTAMA menulis status.json; lewat = gagal jelas (bukan menunggu 10 menit). */
    private val ackTimeoutMs: Long = 45_000L,
    private val maxBytes: Long = DownloadLimits.MAX_BYTES,
    /** Umur heartbeat worker (ms) bila diketahui; null = tidak ada tanda hidup. Dipakai agar worker yang sibuk tidak dianggap mati. */
    private val heartbeatAgeMs: () -> Long? = { null },
) : DownloadProvider {

    override val id = ID
    override val label = "Termux Bridge (opsional)"

    override fun availability(): Availability {
        if (!enabled()) return Availability.NotReady("Bridge dimatikan (nyalakan manual di Settings → Downloader)")
        val reason = bridge().unavailableReason()
        return if (reason == null) Availability.Ready else Availability.NotReady("Termux Bridge tidak aktif: $reason" + (unavailableHint()?.let { " — $it" } ?: ""))
    }

    override fun cannotHandleReason(url: String, options: ProviderOptions): String? {
        (availability() as? Availability.NotReady)?.let { return it.reason }
        if (options.target == DownloadTarget.ARCHIVE || options.target == DownloadTarget.PLUGIN) return "hanya untuk tautan media"
        if (UrlRules.hasDirectFileExtension(url)) return "tautan berkas langsung ditangani HTTP langsung"
        if (UrlClassifier.classify(url) is UrlKind.DirectOrGitHub) return "tautan GitHub/berkas ditangani resolver langsung"
        return null
    }

    /** Resolusi terjadi di worker; di sini hanya memvalidasi URL. */
    override fun resolve(url: String, options: ProviderOptions, token: CancelToken): ResolveResult {
        val clean = UrlRules.withoutFragment(url)
        UrlRules.validate(clean)?.let { return ResolveResult.Unsupported(it) }
        return ResolveResult.Resolved(clean)
    }

    override fun download(entry: DownloadEntry, resolved: ResolveResult.Resolved, ctx: FetchContext): FetchOutcome {
        val b = bridge()
        b.unavailableReason()?.let { return FetchOutcome.Retry("Bridge tidak tersedia: $it") }

        val jobId = entry.externalId ?: b.newJobId().also { ctx.setExternalId(it) }
        if (!File(b.jobDir(jobId), "job.json").isFile) {
            val url = resolved.url.toByteArray(Charsets.UTF_8)
            when (val s = b.stageInput(jobId, URL_FILE, url.inputStream())) {
                is SubmitResult.Submitted -> Unit
                is SubmitResult.Unavailable -> return FetchOutcome.Retry(s.reason)
                is SubmitResult.Invalid -> return FetchOutcome.Fatal(s.reason)
            }
            val job = BridgeJob(jobId, BridgeJobType.FETCH_MEDIA, URL_FILE, params = mapOf("target" to "media"))
            when (val s = b.submit(job)) {
                is SubmitResult.Submitted -> Unit
                is SubmitResult.Unavailable -> return FetchOutcome.Retry(s.reason)
                is SubmitResult.Invalid -> return FetchOutcome.Fatal(s.reason)
            }
        }

        val started = System.currentTimeMillis()
        var acked = false
        ctx.progress.report(0, 100)
        while (true) {
            if (ctx.token.isCancelled) return FetchOutcome.Interrupted
            when (val st = b.readStatus(jobId)) {
                StatusResult.Pending -> if (!acked) {
                    val hb = heartbeatAgeMs()
                    val alive = hb != null && hb < HEARTBEAT_FRESH_MS
                    // Worker hidup tetapi sibuk dengan job lain: beri waktu lebih lama sebelum menyerah.
                    val limit = if (alive) ackTimeoutMs * 4 else ackTimeoutMs
                    if (System.currentTimeMillis() - started > limit) {
                        return fatalAndCleanup(
                            b, jobId, ctx,
                            if (alive) "Worker Termux hidup tetapi belum mengambil job dalam ${limit / 1000} dtk — antrean worker mungkin penuh"
                            else "Worker Termux belum menjawab dalam ${limit / 1000} dtk (tanpa heartbeat) — jalankan worker di Termux (docs/BRIDGE.md) atau matikan Manual Bridge",
                        )
                    }
                }
                is StatusResult.Unavailable -> return FetchOutcome.Retry("Bridge tidak tersedia: ${st.reason}")
                is StatusResult.Invalid -> return fatalAndCleanup(b, jobId, ctx, "Status worker tidak valid: ${st.reason}")
                is StatusResult.Found -> {
                    acked = true
                    val s = st.status
                    when (s.state) {
                        BridgeState.QUEUED, BridgeState.RUNNING, BridgeState.UNKNOWN -> ctx.progress.report(s.progress.toLong(), 100)
                        BridgeState.ERROR -> return fatalAndCleanup(b, jobId, ctx, s.message.ifBlank { "Worker Termux melaporkan kegagalan" })
                        BridgeState.DONE -> return collect(b, jobId, s.outputFile, ctx)
                    }
                }
            }
            if (System.currentTimeMillis() - started > maxWaitMs) {
                return fatalAndCleanup(b, jobId, ctx, "Worker Termux tidak merespons (${maxWaitMs / 60_000} menit)")
            }
            if (ctx.token.sleep(pollMs)) return FetchOutcome.Interrupted
        }
    }

    override fun discard(entry: DownloadEntry) {
        val jobId = entry.externalId ?: return
        runCatching { bridge().cleanup(jobId) }
    }

    private fun collect(b: TermuxBridge, jobId: String, output: File?, ctx: FetchContext): FetchOutcome {
        if (output == null) return fatalAndCleanup(b, jobId, ctx, "Worker selesai tanpa berkas keluaran yang valid")
        return try {
            ctx.part.delete()
            ctx.part.file.parentFile?.mkdirs()
            var total = 0L
            output.inputStream().use { input ->
                ctx.part.file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (ctx.token.reason == CancelToken.Reason.CANCEL) return FetchOutcome.Interrupted
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > maxBytes) throw IOException("Berkas keluaran melebihi batas ukuran")
                        out.write(buf, 0, n)
                    }
                }
            }
            val name = output.name
            ctx.progress.report(100, 100)
            b.cleanup(jobId)
            ctx.setExternalId(null)
            FetchOutcome.Fetched(FetchedFile(suggestedName = name))
        } catch (e: IOException) {
            ctx.part.delete()
            FetchOutcome.Retry("Gagal menyalin hasil dari bridge: ${e.message}")
        }
    }

    private fun fatalAndCleanup(b: TermuxBridge, jobId: String, ctx: FetchContext, message: String): FetchOutcome {
        runCatching { b.cleanup(jobId) }
        ctx.setExternalId(null)
        return FetchOutcome.Fatal(message)
    }

    companion object {
        const val ID = "termux-bridge"
        const val URL_FILE = "url.txt"
        private const val HEARTBEAT_FRESH_MS = 60_000L
    }
}
