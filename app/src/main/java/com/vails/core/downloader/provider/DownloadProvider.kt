package com.vails.core.downloader.provider

import com.vails.core.downloader.CancelToken
import com.vails.core.downloader.DownloadEntry
import com.vails.core.downloader.DownloadTarget
import com.vails.core.downloader.FetchedFile
import com.vails.core.downloader.engine.FetchContext
import com.vails.core.downloader.engine.FetchOutcome
import com.vails.core.downloader.exec.HttpTransport

/** Opsi yang diturunkan dari entri + Settings; diteruskan ke provider saat resolve. */
data class ProviderOptions(
    val target: DownloadTarget,
    val videoQuality: String = "1080",
    val audioOnly: Boolean = false,
)

/** Hasil tahap resolve. Provider yang tidak mampu WAJIB memberi alasan yang bisa dibaca pengguna. */
sealed class ResolveResult {
    /** [url] siap diunduh (https). [fileName]/[mimeHint] dari server API bila ada; [note] info tambahan. */
    data class Resolved(
        val url: String,
        val fileName: String? = null,
        val mimeHint: String? = null,
        val note: String? = null,
    ) : ResolveResult()

    /** Provider ini tidak bisa menangani tautan (platform tak didukung, konten privat, dll). Boleh coba provider lain. */
    data class Unsupported(val reason: String) : ResolveResult()

    /** Gagal saat resolve. [retryable] = sementara (jaringan, rate limit, 5xx). */
    data class Failed(val message: String, val retryable: Boolean, val retryAfterMs: Long? = null) : ResolveResult()

    object Interrupted : ResolveResult()
}

sealed class Availability {
    object Ready : Availability()
    data class NotReady(val reason: String) : Availability()
}

/**
 * Satu sumber unduhan. Tidak boleh menyentuh UI maupun antrean. Tahap download menulis ke
 * [FetchContext.part]; SHA-256, Zip Slip, dan commit dikerjakan Finalizer (exec) untuk SEMUA provider.
 */
interface DownloadProvider {
    val id: String
    val label: String

    /** Provider cadangan: hanya dicoba (mode otomatis) bila tidak ada provider lain yang cocok. */
    val isFallback: Boolean get() = false

    /** Apakah provider siap dipakai (mis. endpoint API sudah diisi, Termux Bridge aktif). */
    fun availability(): Availability

    /** null = bisa menangani; selain itu alasan singkat kenapa tidak. */
    fun cannotHandleReason(url: String, options: ProviderOptions): String?

    fun canHandle(url: String, options: ProviderOptions): Boolean = cannotHandleReason(url, options) == null

    fun resolve(url: String, options: ProviderOptions, token: CancelToken): ResolveResult

    fun download(entry: DownloadEntry, resolved: ResolveResult.Resolved, ctx: FetchContext): FetchOutcome

    /** Bersihkan sumber daya eksternal (mis. job Termux) saat entri dibatalkan/dihapus/gagal permanen. */
    fun discard(entry: DownloadEntry) {}
}

/** Unduh [url] https ke .part lewat [HttpTransport]; dipakai bersama oleh provider berbasis HTTP. */
internal fun fetchToPart(
    transport: HttpTransport,
    url: String,
    ctx: FetchContext,
    maxBytes: Long,
    rejectHtml: Boolean,
    nameOverride: String?,
    mimeOverride: String?,
): FetchOutcome = when (
    val r = transport.download(url, ctx.part, ctx.token, ctx.progress, maxBytes, rejectHtml)
) {
    is HttpTransport.Result.Ok ->
        FetchOutcome.Fetched(FetchedFile(suggestedName = nameOverride ?: r.fileName, mimeHint = mimeOverride ?: r.contentType))
    is HttpTransport.Result.Retry -> FetchOutcome.Retry(r.message, r.retryAfterMs)
    is HttpTransport.Result.Fatal -> FetchOutcome.Fatal(r.message)
    HttpTransport.Result.Interrupted -> FetchOutcome.Interrupted
}
