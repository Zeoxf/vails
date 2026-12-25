package com.vails.core.downloader.provider

import com.vails.core.downloader.CancelToken
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Membungkus `provider.resolve` dengan batas waktu + percobaan ulang menurut [ProviderPolicy].
 * Tanpa kebijakan (timeout 0, retries 0) perilakunya identik dengan memanggil resolve langsung.
 *
 * Batasan: HttpURLConnection yang sedang memblokir tidak bisa diinterupsi; thread yatim berakhir sendiri
 * oleh read timeout transport. Hasilnya tetap dibuang (tidak dipakai) setelah batas waktu lewat.
 */
object ResolveGuard {
    private val pool = Executors.newCachedThreadPool { r -> Thread(r, "vails-resolve").apply { isDaemon = true } }

    fun resolve(
        provider: DownloadProvider,
        url: String,
        options: ProviderOptions,
        token: CancelToken,
        policy: ProviderPolicy,
        onRetry: (attempt: Int, reason: String) -> Unit = { _, _ -> },
    ): ResolveResult {
        val p = policy.normalized()
        var attempt = 0
        while (true) {
            val r = once(provider, url, options, token, p.timeoutSec)
            if (r !is ResolveResult.Failed || !r.retryable || attempt >= p.retries) return r
            attempt++
            onRetry(attempt, r.message)
            val wait = r.retryAfterMs?.coerceIn(500L, 10_000L) ?: (1_000L shl (attempt - 1)).coerceAtMost(8_000L)
            if (token.sleep(wait)) return ResolveResult.Interrupted
        }
    }

    private fun once(provider: DownloadProvider, url: String, options: ProviderOptions, token: CancelToken, timeoutSec: Int): ResolveResult {
        if (timeoutSec <= 0) return provider.resolve(url, options, token)
        val future = pool.submit(Callable<ResolveResult> { provider.resolve(url, options, token) })
        val deadline = System.currentTimeMillis() + timeoutSec * 1_000L
        while (true) {
            try {
                return future.get(300L, TimeUnit.MILLISECONDS)
            } catch (e: TimeoutException) {
                if (token.isCancelled) {
                    future.cancel(true)
                    return ResolveResult.Interrupted
                }
                if (System.currentTimeMillis() >= deadline) {
                    future.cancel(true)
                    return ResolveResult.Failed("Batas waktu $timeoutSec dtk habis", retryable = true)
                }
            } catch (e: InterruptedException) {
                future.cancel(true)
                Thread.currentThread().interrupt()
                return ResolveResult.Interrupted
            } catch (e: ExecutionException) {
                val c = e.cause
                return ResolveResult.Failed("Galat resolve: ${c?.javaClass?.simpleName ?: "?"}: ${c?.message ?: ""}".trim(), retryable = false)
            }
        }
    }
}
