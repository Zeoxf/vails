package com.vails.core.downloader.provider

import com.vails.core.downloader.CancelToken
import com.vails.core.downloader.DownloadEntry
import com.vails.core.downloader.DownloadLimits
import com.vails.core.downloader.DownloadTarget
import com.vails.core.downloader.UrlRules
import com.vails.core.downloader.engine.FetchContext
import com.vails.core.downloader.engine.FetchOutcome
import com.vails.core.downloader.exec.HttpTransport

/**
 * Unduh berkas langsung lewat HTTPS ke cacheDir/<id>.part (resume Range/If-Range, redirect divalidasi).
 * SHA-256 diperiksa oleh Finalizer segera setelah .part lengkap (satu kali, untuk semua provider); berkas dengan
 * hash salah dibuang dan item menjadi FAILED. Selalu siap; tidak butuh Termux maupun pengaturan.
 */
class DirectHttpProvider(
    private val transport: HttpTransport,
    private val maxBytes: Long = DownloadLimits.MAX_BYTES,
) : DownloadProvider {

    override val id = ID
    override val label = "HTTP langsung"
    override val isFallback = true

    override fun availability(): Availability = Availability.Ready

    override fun cannotHandleReason(url: String, options: ProviderOptions): String? {
        UrlRules.validate(UrlRules.withoutFragment(url))?.let { return it }
        if (UrlRules.hasDirectFileExtension(url) || options.target == DownloadTarget.ARCHIVE || options.target == DownloadTarget.PLUGIN) return null
        return "tautan bukan berkas langsung (tanpa ekstensi berkas yang dikenal)"
    }

    override fun resolve(url: String, options: ProviderOptions, token: CancelToken): ResolveResult {
        val clean = UrlRules.withoutFragment(url)
        UrlRules.validate(clean)?.let { return ResolveResult.Unsupported(it) }
        return ResolveResult.Resolved(clean)
    }

    override fun download(entry: DownloadEntry, resolved: ResolveResult.Resolved, ctx: FetchContext): FetchOutcome {
        val rejectHtml = UrlRules.extensionOf(resolved.url) !in HTML_EXT
        return fetchToPart(transport, resolved.url, ctx, maxBytes, rejectHtml, resolved.fileName, resolved.mimeHint,
            extraHeaders = mapOf("User-Agent" to HttpTransport.BROWSER_UA))
    }

    companion object {
        const val ID = "direct-http"
        private val HTML_EXT = setOf("html", "htm", "xhtml")
    }
}
