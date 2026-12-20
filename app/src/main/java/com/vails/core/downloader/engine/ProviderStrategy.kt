package com.vails.core.downloader.engine

import com.vails.core.downloader.DownloadEntry
import com.vails.core.downloader.UrlRules
import com.vails.core.downloader.provider.ProviderOptions
import com.vails.core.downloader.provider.ProviderRegistry
import com.vails.core.downloader.provider.ProviderSettings
import com.vails.core.downloader.provider.ResolveResult

/**
 * Strategi cadangan (menerima semua entri) yang mendelegasikan ke [ProviderRegistry]:
 * pilih provider (otomatis/manual) → resolve → download. Alasan gagal dari tiap provider dikumpulkan menjadi
 * satu pesan yang jelas (mis. "platform tidak didukung", "API belum diatur", "Termux tidak aktif").
 */
class ProviderStrategy(
    private val registry: ProviderRegistry,
    private val settings: () -> ProviderSettings,
) : DownloadStrategy {

    override val id = ID
    override val label = "Provider"

    override fun accepts(entry: DownloadEntry): Boolean = true

    override fun fetch(entry: DownloadEntry, ctx: FetchContext): FetchOutcome {
        val s = settings()
        val options = ProviderOptions(entry.target, s.videoQuality, s.audioOnly)
        val url = UrlRules.withoutFragment(entry.url)

        val plan = when (val p = registry.plan(url, options, entry.provider)) {
            is ProviderRegistry.Plan.Error -> return FetchOutcome.Fatal(p.message)
            is ProviderRegistry.Plan.Ok -> p
        }

        val problems = ArrayList<String>()
        var retry: FetchOutcome.Retry? = null
        for (provider in plan.candidates) {
            when (val r = provider.resolve(url, options, ctx.token)) {
                is ResolveResult.Resolved -> {
                    if (entry.provider != provider.id) ctx.setProvider(provider.id)
                    return provider.download(entry, r, ctx)
                }
                is ResolveResult.Unsupported -> problems += "${provider.label}: ${r.reason}"
                is ResolveResult.Failed -> {
                    problems += "${provider.label}: ${r.message}"
                    if (r.retryable && retry == null) retry = FetchOutcome.Retry(r.message, r.retryAfterMs)
                }
                ResolveResult.Interrupted -> return FetchOutcome.Interrupted
            }
        }
        retry?.let { return it }
        return FetchOutcome.Fatal(compose(url, problems, plan.skipped))
    }

    override fun discard(entry: DownloadEntry) {
        registry.byId(entry.provider)?.let { runCatching { it.discard(entry) } }
    }

    private fun compose(url: String, problems: List<String>, skipped: List<String>): String {
        val host = ProviderRegistry.hostLabel(url)
        val sb = StringBuilder("Tidak bisa mengunduh dari $host. ")
        if (problems.isNotEmpty()) sb.append(problems.joinToString("; ")).append(". ")
        if (skipped.isNotEmpty()) sb.append("Tidak dipakai — ").append(skipped.joinToString("; ")).append(". ")
        sb.append("Atur provider di Settings → Downloader.")
        return sb.toString().take(700)
    }

    companion object {
        const val ID = "provider"
    }
}
