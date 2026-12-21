package com.vails.core.downloader.engine

import com.vails.core.downloader.DownloadEntry
import com.vails.core.downloader.DownloadStatus
import com.vails.core.downloader.UrlRules
import com.vails.core.downloader.provider.DownloadProvider
import com.vails.core.downloader.provider.ProviderOptions
import com.vails.core.downloader.provider.ProviderPolicy
import com.vails.core.downloader.provider.ResolveGuard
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
    private val offer: (String, List<String>) -> Unit = { _, _ -> },
    /** Kebijakan resolve per provider (batas waktu + percobaan ulang). Default = perilaku lama. */
    private val policy: (String) -> ProviderPolicy = { ProviderPolicy() },
) : DownloadStrategy {

    override val id = ID
    override val label = "Provider"

    override fun accepts(entry: DownloadEntry): Boolean = true

    override fun fetch(entry: DownloadEntry, ctx: FetchContext): FetchOutcome {
        val s = settings()
        val options = ProviderOptions(entry.target, s.videoQuality, s.audioOnly)
        val url = UrlRules.withoutFragment(entry.url)

        ctx.setPhase(DownloadStatus.RESOLVING)
        val trail = ArrayList<String>()
        fun publish(resolved: String? = null) = ctx.setTrace(trail.joinToString(" → "), resolved)

        val plan = when (val p = registry.plan(url, options, entry.provider)) {
            is ProviderRegistry.Plan.Error -> {
                trail += "Rencana ✗"
                publish()
                return FetchOutcome.Fatal(p.message)
            }
            is ProviderRegistry.Plan.Ok -> p
        }

        val problems = ArrayList<String>()
        var retry: FetchOutcome.Retry? = null
        for (provider in plan.candidates) {
            val name = shortName(provider)
            trail += "$name…"          // tahap Resolving
            publish()
            val resolveResult = ResolveGuard.resolve(provider, entry.url, options, ctx.token, policy(provider.id)) { n, why ->
                trail[trail.lastIndex] = "$name… ↻$n"
                publish()
                com.vails.core.diag.DiagLog.add("resolve", "${provider.id}: coba ulang $n — ${why.take(120)}")
            }
            when (val r = resolveResult) {
                is ResolveResult.Resolved -> {
                    trail[trail.lastIndex] = "$name ✓" + traceSuffix(r.trace)
                    r.meta?.let { m -> ctx.setMeta(m.title, m.caption, m.author) }
                    trail += "Unduh…"
                    publish(r.url)
                    ctx.setPhase(DownloadStatus.RUNNING)
                    if (entry.provider != provider.id) ctx.setProvider(provider.id)
                    val out = provider.download(entry, r, ctx)
                    trail[trail.lastIndex] = when (out) {
                        is FetchOutcome.Fetched -> "Unduh ✓"
                        FetchOutcome.Interrupted -> "Unduh ⏸"
                        else -> "Unduh ✗"
                    }
                    publish(r.url)
                    // URL ditemukan tetapi unduhan gagal (mis. CDN 403): lanjut ke provider berikutnya, jangan buntu.
                    // Satu kandidat saja = perilaku lama (hasil dikembalikan apa adanya).
                    if (out is FetchOutcome.Fetched) {
                        if (r.extraUrls.isNotEmpty()) runCatching {
                            if (s.pickerMode == com.vails.core.downloader.provider.PickerMode.ASK) offer(entry.id, r.extraUrls)
                            else ctx.enqueueExtra(r.extraUrls)
                        }
                        return out
                    }
                    if (out === FetchOutcome.Interrupted || plan.candidates.size == 1) return out
                    ctx.part.delete()
                    when (out) {
                        is FetchOutcome.Retry -> { problems += "${provider.label}: ${out.message}"; if (retry == null) retry = out }
                        is FetchOutcome.Fatal -> problems += "${provider.label}: ${out.message}"
                        else -> Unit
                    }
                    ctx.setPhase(DownloadStatus.RESOLVING)
                }
                is ResolveResult.Unsupported -> {
                    trail[trail.lastIndex] = "$name ✗" + traceSuffix(r.trace)
                    problems += "${provider.label}: ${r.reason}"
                }
                is ResolveResult.Failed -> {
                    trail[trail.lastIndex] = "$name ✗" + traceSuffix(r.trace)
                    problems += "${provider.label}: ${r.message}"
                    if (r.retryable && retry == null) retry = FetchOutcome.Retry(r.message, r.retryAfterMs)
                }
                ResolveResult.Interrupted -> return FetchOutcome.Interrupted
            }
            publish()
        }
        retry?.let { return it }
        return FetchOutcome.Fatal(compose(url, problems, plan.skipped))
    }

    private fun traceSuffix(t: String?): String = if (t.isNullOrBlank()) "" else " [$t]"

    private fun shortName(p: DownloadProvider): String = when (p.id) {
        "api-chain" -> "API chain"
        "configurable-api" -> "API utama"
        "backup-endpoints" -> "API cadangan"
        "termux-bridge" -> "Bridge"
        "github-release" -> "GitHub"
        "direct-http" -> "Direct"
        "pinterest" -> "Pinterest"
        "tiktok-web" -> "TikTok web"
        else -> p.label.take(16)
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
