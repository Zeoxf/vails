package com.vails.core.downloader.engine

import com.vails.contract.BridgeJob
import com.vails.contract.BridgeJobType
import com.vails.contract.BridgeState
import com.vails.contract.StatusResult
import com.vails.contract.SubmitResult
import com.vails.contract.TermuxBridge
import com.vails.core.downloader.CancelToken
import com.vails.core.downloader.DownloadEntry
import com.vails.core.downloader.DownloadTarget
import com.vails.core.downloader.FetchedFile
import com.vails.core.downloader.UrlRules
import java.io.File
import java.io.IOException

/**
 * Tautan halaman media (tanpa ekstensi berkas) diserahkan ke worker Termux lewat job `fetch.media`:
 * URL ditulis ke inbox/<jobId>/in/url.txt, hasil dibaca dari outbox/<jobId>/ lalu disalin ke .part.
 * Opsional: bila bridge tidak tersedia, [accepts] false dan DirectHttp mengambil alih.
 */
class TermuxBridgeJobStrategy(
    private val bridge: () -> TermuxBridge,
    private val pollMs: Long = 1_500L,
    private val maxWaitMs: Long = 30 * 60 * 1000L,
    private val maxBytes: Long = DirectHttpStrategy.DEFAULT_MAX_BYTES,
) : DownloadStrategy {

    override val id = ID
    override val label = "Termux Bridge"

    override fun accepts(entry: DownloadEntry): Boolean =
        entry.target == DownloadTarget.MEDIA &&
            !UrlRules.hasDirectFileExtension(entry.url) &&
            bridge().isAvailable()

    override fun fetch(entry: DownloadEntry, ctx: FetchContext): FetchOutcome {
        val b = bridge()
        b.unavailableReason()?.let { return FetchOutcome.Retry("Bridge tidak tersedia: $it") }

        val jobId = entry.externalId ?: b.newJobId().also { ctx.setExternalId(it) }
        if (!File(b.jobDir(jobId), "job.json").isFile) {
            val url = UrlRules.withoutFragment(entry.url).toByteArray(Charsets.UTF_8)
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
        ctx.progress.report(0, 100)
        while (true) {
            if (ctx.token.isCancelled) return FetchOutcome.Interrupted
            when (val st = b.readStatus(jobId)) {
                StatusResult.Pending -> Unit
                is StatusResult.Unavailable -> return FetchOutcome.Retry("Bridge tidak tersedia: ${st.reason}")
                is StatusResult.Invalid -> return fatalAndCleanup(b, jobId, ctx, "Status worker tidak valid: ${st.reason}")
                is StatusResult.Found -> {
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
        const val ID = "termux-bridge-job"
        const val URL_FILE = "url.txt"
    }
}
