package com.vails.core.downloader.provider

import com.vails.core.downloader.UrlRules

/**
 * Daftar provider + kebijakan pemilihan.
 *  - AUTO: semua provider yang `canHandle` dicoba berurutan (urutan daftar); provider cadangan (HTTP langsung)
 *    hanya ditambahkan bila tidak ada yang cocok. Provider yang pernah dipakai entri diprioritaskan.
 *  - MANUAL: hanya provider pilihan pengguna; bila belum siap / tidak cocok, alasan dikembalikan apa adanya
 *    (tidak diam-diam pindah ke provider lain).
 */
class ProviderRegistry(
    providers: List<DownloadProvider>,
    private val settings: () -> ProviderSettings,
) {
    private val list = providers.toList()

    init {
        require(list.isNotEmpty()) { "Registry butuh minimal satu provider" }
        require(list.map { it.id }.toSet().size == list.size) { "id provider harus unik" }
    }

    class Status(val provider: DownloadProvider, val availability: Availability)

    sealed class Plan {
        /** [candidates] berurutan; [skipped] = "label: alasan" untuk provider yang tidak dipakai (bahan pesan galat). */
        data class Ok(val candidates: List<DownloadProvider>, val skipped: List<String>) : Plan()
        data class Error(val message: String) : Plan()
    }

    fun all(): List<DownloadProvider> = list

    fun byId(id: String?): DownloadProvider? = list.firstOrNull { it.id == id }

    fun statuses(): List<Status> = list.map { Status(it, it.availability()) }

    fun plan(url: String, options: ProviderOptions, preferredId: String? = null): Plan {
        val s = settings()
        if (s.mode == ProviderMode.MANUAL) return planManual(s, url, options)

        val ok = ArrayList<DownloadProvider>()
        val skipped = ArrayList<String>()
        for (p in list) {
            val why = p.cannotHandleReason(url, options)
            if (why == null) ok += p else skipped += "${p.label}: $why"
        }
        if (ok.isEmpty() && !isKnownSocial(url)) { // halaman sosial: Direct hanya akan mengambil HTML
            list.filter { it.isFallback }.forEach { ok += it }
        }
        if (preferredId != null) {
            val i = ok.indexOfFirst { it.id == preferredId }
            if (i > 0) ok.add(0, ok.removeAt(i))
        }
        return Plan.Ok(ok, skipped)
    }

    private fun isKnownSocial(url: String): Boolean {
        val clean = com.vails.core.downloader.UrlClassifier.clean(url)
        return when (val k = com.vails.core.downloader.UrlClassifier.classify(clean)) {
            is com.vails.core.downloader.UrlKind.TikTok -> true
            is com.vails.core.downloader.UrlKind.SocialConfigurable ->
                k.platform != com.vails.core.downloader.UrlClassifier.hostOf(clean)
            else -> false
        }
    }

    private fun planManual(s: ProviderSettings, url: String, options: ProviderOptions): Plan {
        val p = byId(s.manualProviderId)
            ?: return Plan.Error("Mode manual aktif tetapi provider belum dipilih — pilih di Settings → Downloader atau kembali ke Otomatis")
        (p.availability() as? Availability.NotReady)?.let { return Plan.Error("${p.label} belum siap: ${it.reason}") }
        p.cannotHandleReason(url, options)?.let { return Plan.Error("${p.label} tidak bisa menangani tautan ini: $it") }
        return Plan.Ok(listOf(p), emptyList())
    }

    companion object {
        fun hostLabel(url: String): String = try {
            java.net.URI(UrlRules.withoutFragment(url)).host ?: url.take(40)
        } catch (e: Exception) {
            url.take(40)
        }
    }
}
