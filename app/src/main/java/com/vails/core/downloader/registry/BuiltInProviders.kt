package com.vails.core.downloader.registry

/**
 * Cadangan MINIMAL terakhir bila registry Raw dan cache sama-sama tidak ada. Hanya layanan yang sudah dipakai bot WA
 * pemilik proyek (tikwm, backend btch) + fxtwitter. Daftar lengkap ada di `release/providers.json` (untuk diunggah ke GitHub Raw).
 */
object BuiltInProviders {
    private fun g(id: String, name: String, ep: String, platform: String?, prio: Int, mode: RequestMode = RequestMode.GET, gap: Long = 0, notes: String = "") =
        ProviderDescriptor(
            id = id, name = name, adapter = AdapterType.GENERIC_JSON_MEDIA, endpoint = ep, mode = mode,
            platforms = platform?.let { setOf(it) } ?: emptySet(), priority = prio, minIntervalMs = gap,
            notes = notes, source = ProviderSource.BUILTIN,
        )

    val list: List<ProviderDescriptor> = listOf(
        g("tikwm-post", "TikWM (POST)", "https://www.tikwm.com/api/?url={url}&hd=1", "tiktok", 10, RequestMode.POST_FORM, 1100, "pola func/ttdl.js bot WA"),
        g("tikwm-get", "TikWM (GET)", "https://www.tikwm.com/api/?url={url}&hd=1", "tiktok", 11, RequestMode.GET, 1100),
        g("fxtwitter", "FxTwitter", "https://api.fxtwitter.com/{user}/status/{id}", "x", 20),
        g("tioo-ttdl", "btch · TikTok", "https://backend1.tioo.eu.org/ttdl?url={url}", "tiktok", 30),
        g("tioo-igdl", "btch · Instagram", "https://backend1.tioo.eu.org/igdl?url={url}", "instagram", 30),
        g("tioo-pinterest", "btch · Pinterest", "https://backend1.tioo.eu.org/pinterest?url={url}", "pinterest", 30),
        g("tioo-fbdown", "btch · Facebook", "https://backend1.tioo.eu.org/fbdown?url={url}", "facebook", 30),
        g("tioo-twitter", "btch · X/Twitter", "https://backend1.tioo.eu.org/twitter?url={url}", "x", 30),
        g("tioo-youtube", "btch · YouTube", "https://backend1.tioo.eu.org/youtube?url={url}", "youtube", 30),
    )
}
