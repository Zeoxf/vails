package com.vails.core.downloader.provider

import com.vails.core.downloader.CancelToken
import com.vails.core.downloader.UrlRules

/**
 * Dry-Run (1.2.2 part 9): jalankan tahap RESOLVE saja untuk satu tautan contoh — tidak mengunduh,
 * tidak menulis antrean/Pustaka, tidak menyentuh folder tujuan. Alamat hasil hanya ditampilkan HOST-nya
 * (URL bertanda tangan tidak bocor ke layar/log).
 */
data class DryRunReport(
    val providerId: String,
    val label: String,
    /** null = diuji; selain itu alasan provider dilewati (belum siap / tidak cocok). */
    val skippedReason: String?,
    val ok: Boolean,
    val summary: String,
    val tookMs: Long,
    val resolvedHost: String? = null,
    val alternates: Int = 0,
    val extraItems: Int = 0,
    val trace: String? = null,
    val attempts: Int = 1,
)

object ProviderDryRun {
    /** Uji semua provider yang akan dicoba untuk [url] menurut rencana registry (mode otomatis/manual ikut berlaku). */
    fun runPlan(
        registry: ProviderRegistry,
        url: String,
        options: ProviderOptions,
        policyOf: (String) -> ProviderPolicy,
        token: CancelToken,
    ): List<DryRunReport> {
        UrlRules.validate(UrlRules.withoutFragment(url))?.let {
            return listOf(DryRunReport("-", "Tautan", it, false, "Tautan tidak valid: $it", 0L))
        }
        return when (val plan = registry.plan(url, options, null)) {
            is ProviderRegistry.Plan.Error -> listOf(DryRunReport("-", "Rencana", plan.message, false, plan.message, 0L))
            is ProviderRegistry.Plan.Ok -> {
                val out = ArrayList<DryRunReport>()
                for (p in plan.candidates) {
                    if (token.isCancelled) break
                    out += runOne(p, url, options, policyOf(p.id), token)
                }
                plan.skipped.forEach { out += DryRunReport("-", it.substringBefore(':'), it.substringAfter(": ", it), false, "dilewati", 0L) }
                if (out.isEmpty()) out += DryRunReport("-", "Rencana", "tidak ada provider yang cocok", false, "Tidak ada provider yang cocok untuk tautan ini", 0L)
                out
            }
        }
    }

    fun runOne(provider: DownloadProvider, url: String, options: ProviderOptions, policy: ProviderPolicy, token: CancelToken): DryRunReport {
        (provider.availability() as? Availability.NotReady)?.let {
            return DryRunReport(provider.id, provider.label, it.reason, false, "belum siap — ${it.reason}", 0L)
        }
        val t0 = System.currentTimeMillis()
        var attempts = 1
        val r = ResolveGuard.resolve(provider, UrlRules.withoutFragment(url), options, token, policy) { n, _ -> attempts = n + 1 }
        val took = System.currentTimeMillis() - t0
        return when (r) {
            is ResolveResult.Resolved -> DryRunReport(
                provider.id, provider.label, null, true, "✓ alamat media ditemukan" + (r.note?.let { " ($it)" } ?: ""), took,
                resolvedHost = ProviderRegistry.hostLabel(r.url), alternates = r.alternates.size, extraItems = r.extraUrls.size,
                trace = r.trace, attempts = attempts,
            )
            is ResolveResult.Unsupported -> DryRunReport(provider.id, provider.label, null, false, "✗ tidak didukung: ${r.reason}", took, trace = r.trace, attempts = attempts)
            is ResolveResult.Failed -> DryRunReport(
                provider.id, provider.label, null, false,
                "✗ gagal${if (r.retryable) " (sementara)" else ""}: ${r.message}", took, trace = r.trace, attempts = attempts,
            )
            ResolveResult.Interrupted -> DryRunReport(provider.id, provider.label, null, false, "dibatalkan", took, attempts = attempts)
        }
    }

    fun format(reports: List<DryRunReport>): String = reports.joinToString("\n\n") { r ->
        buildString {
            append("• ").append(r.label).append(": ").append(r.summary)
            if (r.tookMs > 0) append("  [").append(r.tookMs).append(" ms")
                .append(if (r.attempts > 1) ", ${r.attempts}× coba" else "").append("]")
            r.resolvedHost?.let { append("\n   host: ").append(it) }
            if (r.alternates > 0 || r.extraItems > 0) append("\n   cadangan: ${r.alternates} · item lain: ${r.extraItems}")
            r.trace?.takeIf { it.isNotBlank() }?.let { append("\n   jejak: ").append(it.take(300)) }
        }
    }
}
