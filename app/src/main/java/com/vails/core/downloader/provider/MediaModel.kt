package com.vails.core.downloader.provider

/** Jenis media hasil resolve (padanan `AssetKind` di kontrak, tetapi lokal untuk Downloader). */
enum class MediaKind { VIDEO, PHOTO, AUDIO }

/** Satu berkas dalam satu postingan (video tunggal, atau satu elemen carousel/picker). [alternates] = URL setara cadangan. */
data class MediaItem(val kind: MediaKind, val url: String, val alternates: List<String> = emptyList(), val label: String? = null)

/** Metadata postingan; semua opsional. Sudah disanitasi (tanpa karakter kontrol, panjang dibatasi). */
data class MediaMeta(
    val title: String? = null,
    val caption: String? = null,
    val author: String? = null,
    val sourceUrl: String? = null,
    val platform: String? = null,
) {
    val isEmpty: Boolean get() = title == null && caption == null && author == null
}

data class ExtractedMedia(val items: List<MediaItem>, val meta: MediaMeta, val note: String? = null)

/** Hasil satu adapter terhadap satu respons endpoint. */
sealed class AdapterResult {
    class Media(val media: ExtractedMedia) : AdapterResult()
    /** Platform/konten tidak didukung endpoint ini — BUKAN kegagalan endpoint (tidak menghukum kesehatannya). */
    class Unsupported(val reason: String) : AdapterResult()
    class Failed(val message: String, val retryable: Boolean, val retryAfterMs: Long? = null, val rateLimited: Boolean = false) : AdapterResult()
}

/** Cara carousel/picker ditangani (Pengaturan → Downloader). */
enum class PickerMode(val label: String) {
    ALL_MEDIA("Semua foto/video (tanpa musik)"),
    ALL_WITH_AUDIO("Semua + audio pendamping"),
    FIRST_ONLY("Hanya item pertama"),
    ASK("Tanya dulu (pilih item)");

    companion object { fun fromName(n: String?) = values().firstOrNull { it.name == n } ?: ALL_MEDIA }
}

internal object ResponseText {
    fun isRateLimit(msg: String): Boolean {
        val m = msg.lowercase()
        return "limit" in m || "too many" in m || "429" in m || ("rate" in m && "exceed" in m)
    }

    fun clean(s: String?, max: Int): String? {
        val t = s?.filter { it == '\n' || !it.isISOControl() }?.replace(Regex("[ \\t]+"), " ")?.trim()?.take(max)
        return t?.takeIf { it.isNotEmpty() && !it.startsWith("http://") && !it.startsWith("https://") }
    }
}

/** Referensi postingan yang diekstrak dari tautan (untuk placeholder `{id}`/`{user}` dan nama berkas). */
data class PostRef(val platform: String, val id: String?, val user: String?)

object PostRefs {
    private val ID_OK = Regex("^[A-Za-z0-9_-]{4,64}$")
    private val USER_OK = Regex("^[A-Za-z0-9_.]{1,40}$")

    fun parse(url: String, platform: String): PostRef {
        val path = runCatching { java.net.URI(url.substringBefore('#')).path.orEmpty() }.getOrDefault("")
        val q = runCatching { java.net.URI(url.substringBefore('#')).rawQuery.orEmpty() }.getOrDefault("")
        fun m(re: String) = Regex(re).find(path)
        var id: String? = null
        var user: String? = null
        when (platform) {
            "tiktok" -> { id = m("/(?:video|photo)/(\\d{8,25})")?.groupValues?.get(1); user = m("/@([^/]+)")?.groupValues?.get(1) }
            "x" -> { m("^/([^/]+)/status(?:es)?/(\\d{5,25})")?.let { user = it.groupValues[1].takeIf { u -> u != "i" }; id = it.groupValues[2] }
                if (id == null) id = m("/status(?:es)?/(\\d{5,25})")?.groupValues?.get(1) }
            "instagram" -> id = m("/(?:p|reel|reels|tv)/([A-Za-z0-9_-]{5,})")?.groupValues?.get(1)
            "pinterest" -> id = m("/pin/(?:[^/]*--)?(\\d{5,25})")?.groupValues?.get(1)
            "threads" -> { m("/@([^/]+)/post/([A-Za-z0-9_-]+)")?.let { user = it.groupValues[1]; id = it.groupValues[2] } }
            "youtube" -> id = q.split('&').firstOrNull { it.startsWith("v=") }?.substringAfter('=')
                ?: m("^/(?:shorts|live|embed)/([A-Za-z0-9_-]{6,15})")?.groupValues?.get(1)
        }
        return PostRef(platform, id?.takeIf { ID_OK.matches(it) }, user?.takeIf { USER_OK.matches(it) })
    }
}
