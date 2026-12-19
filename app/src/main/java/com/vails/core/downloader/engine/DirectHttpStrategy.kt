package com.vails.core.downloader.engine

import com.vails.core.downloader.DownloadEntry
import com.vails.core.downloader.FetchedFile
import com.vails.core.downloader.UrlRules
import com.vails.core.downloader.exec.HttpTransport

/** Unduh langsung lewat HTTPS ke .part (dengan resume). Strategi cadangan: menerima semua entri. */
class DirectHttpStrategy(
    private val transport: HttpTransport,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
) : DownloadStrategy {

    override val id = ID
    override val label = "HTTP langsung"

    override fun accepts(entry: DownloadEntry): Boolean = true

    override fun fetch(entry: DownloadEntry, ctx: FetchContext): FetchOutcome {
        val rejectHtml = UrlRules.extensionOf(entry.url) !in HTML_EXT
        return when (
            val r = transport.download(
                url = UrlRules.withoutFragment(entry.url),
                part = ctx.part,
                token = ctx.token,
                progress = ctx.progress,
                maxBytes = maxBytes,
                rejectHtml = rejectHtml,
            )
        ) {
            is HttpTransport.Result.Ok -> FetchOutcome.Fetched(FetchedFile(suggestedName = r.fileName, mimeHint = r.contentType))
            is HttpTransport.Result.Retry -> FetchOutcome.Retry(r.message, r.retryAfterMs)
            is HttpTransport.Result.Fatal -> FetchOutcome.Fatal(r.message)
            HttpTransport.Result.Interrupted -> FetchOutcome.Interrupted
        }
    }

    companion object {
        const val ID = "direct-http"
        const val DEFAULT_MAX_BYTES = 4L * 1024 * 1024 * 1024
        private val HTML_EXT = setOf("html", "htm", "xhtml")
    }
}
