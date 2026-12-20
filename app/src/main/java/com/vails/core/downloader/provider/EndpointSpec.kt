package com.vails.core.downloader.provider

import com.vails.core.downloader.UrlRules
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Satu endpoint cadangan dari daftar yang diatur pengguna. Format per baris di Settings:
 *
 *     [#][ruang|][post|]https://host/path?url={url}&opsi=...
 *
 *  - `#` di depan  = baris dinonaktifkan (disimpan, tidak dipakai)
 *  - `ruang|`      = hanya untuk satu platform: tiktok, instagram, facebook, x, youtube, threads, soundcloud, ...
 *                    (tanpa ruang = dicoba untuk semua tautan media)
 *  - `post|`       = kirim POST form (query string di template menjadi badan `application/x-www-form-urlencoded`)
 *  - `{url}`       = tautan media (di-URL-encode); `{rawurl}` = tanpa encode
 * Urutan baris = urutan percobaan. Tidak ada kredensial di sini; bila server butuh kunci, taruh di template sendiri.
 */
data class EndpointSpec(val template: String, val scope: String?, val enabled: Boolean, val post: Boolean = false) {

    val tikTokOnly: Boolean get() = scope == "tiktok"

    fun appliesTo(platform: String): Boolean = scope == null || scope == platform

    private fun filled(mediaUrl: String): String =
        template.replace("{url}", URLEncoder.encode(mediaUrl, "UTF-8")).replace("{rawurl}", mediaUrl)

    /** URL yang dipanggil (untuk POST: tanpa query, query pindah ke [body]). */
    fun build(mediaUrl: String): String = if (post) filled(mediaUrl).substringBefore('?') else filled(mediaUrl)

    fun body(mediaUrl: String): ByteArray? =
        if (post) filled(mediaUrl).substringAfter('?', "").toByteArray(Charsets.UTF_8) else null

    fun label(): String {
        val host = runCatching { java.net.URI(template.substringBefore("{")).host }.getOrNull() ?: template.take(40)
        val path = runCatching { java.net.URI(template.substringBefore("{")).path.trim('/') }.getOrNull().orEmpty()
        return if (path.isNotEmpty() && path != "api") "$host/${path.substringAfterLast('/')}" else host
    }

    companion object {
        /**
         * Default (urutan = prioritas). Semua layanan pihak ketiga — bisa berubah/mati, makanya daftar ini editable.
         *  1-2. tikwm.com (TikTok): POST form lalu GET (pola `func/ttdl.js` bot WA; batas ±1 permintaan/detik).
         *  3-4. tiklydown & douyin.wtf (TikTok, API publik komunitas; TIDAK terjamin hidup — dicoba setelah tikwm, gagal = lanjut).
         *  5-9. backend btch-downloader (`backend1.tioo.eu.org/<layanan>?url=`) — dipakai bot WA lewat paket npm yang sama.
         *       Bentuk JSON-nya tidak seragam; MediaJsonPicker mencari URL media secara generik. Tautan Anda ikut terkirim ke server itu.
         */
        val DEFAULT_LINES: String = listOf(
            "tiktok|post|https://www.tikwm.com/api/?url={url}&hd=1",
            "tiktok|https://www.tikwm.com/api/?url={url}&hd=1",
            "tiktok|https://api.tiklydown.eu.org/api/download/v5?url={url}",
            "tiktok|https://api.douyin.wtf/api/hybrid/video_data?url={url}&minimal=true",
            "tiktok|https://backend1.tioo.eu.org/ttdl?url={url}",
            "instagram|https://backend1.tioo.eu.org/igdl?url={url}",
            "facebook|https://backend1.tioo.eu.org/fbdown?url={url}",
            "x|https://backend1.tioo.eu.org/twitter?url={url}",
            "youtube|https://backend1.tioo.eu.org/youtube?url={url}",
            "https://backend1.tioo.eu.org/aio?url={url}",
        ).joinToString("\n")

        /** Daftar bawaan versi lama (1.1.7–1.2.2). Bila yang tersimpan persis sama, dianggap belum diubah pengguna → diganti default baru. */
        val LEGACY_DEFAULT_LINES: String = listOf(
            "tiktok|post|https://www.tikwm.com/api/?url={url}&hd=1",
            "tiktok|https://www.tikwm.com/api/?url={url}&hd=1",
            "tiktok|https://backend1.tioo.eu.org/ttdl?url={url}",
            "instagram|https://backend1.tioo.eu.org/igdl?url={url}",
            "facebook|https://backend1.tioo.eu.org/fbdown?url={url}",
            "x|https://backend1.tioo.eu.org/twitter?url={url}",
            "youtube|https://backend1.tioo.eu.org/youtube?url={url}",
            "https://backend1.tioo.eu.org/aio?url={url}",
        ).joinToString("\n")

        private val SCOPE = Regex("^[a-z0-9]{1,20}$")

        class Parsed(val specs: List<EndpointSpec>, val errors: List<String>)

        fun parse(text: String): Parsed {
            val specs = ArrayList<EndpointSpec>()
            val errors = ArrayList<String>()
            text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.forEachIndexed { i, raw ->
                var line = raw
                var enabled = true
                if (line.startsWith("#")) { enabled = false; line = line.removePrefix("#").trim() }
                var scope: String? = null
                var post = false
                while (!line.startsWith("http", ignoreCase = true) && '|' in line) {
                    val tok = line.substringBefore('|').trim().lowercase()
                    line = line.substringAfter('|').trim()
                    if (tok == "post") post = true else if (SCOPE.matches(tok)) scope = tok else { line = "?$tok"; break }
                }
                val err = when {
                    !line.startsWith("https://", ignoreCase = true) -> "harus diawali https://"
                    "{url}" !in line && "{rawurl}" !in line -> "tidak memuat {url}"
                    UrlRules.validate(line.replace("{url}", "x").replace("{rawurl}", "x")) != null -> "bukan URL valid"
                    else -> null
                }
                if (err != null) { if (enabled) errors += "Baris ${i + 1}: $err"; return@forEachIndexed }
                specs += EndpointSpec(line, scope, enabled, post)
            }
            return Parsed(specs, errors)
        }
    }
}

/** Hasil pemilihan URL media dari JSON bebas-format milik API pihak ketiga. */
data class PickedMedia(val url: String, val note: String? = null)

/**
 * Pencari URL media generik: API downloader publik (tikwm, lovetik, tiklydown, dst.) tidak seragam, jadi alih-alih
 * parser per-situs kita beri skor pada setiap string URL berdasarkan nama kunci & jalurnya (pola multi-endpoint bot WA).
 * Murni (org.json saja) -> bisa diuji.
 */
object MediaJsonPicker {
    private val RELATIVE_OK = setOf("play", "hdplay", "wmplay", "music", "download", "video")
    private val SKIP_KEYS = listOf("cover", "avatar", "thumb", "poster", "icon", "dynamic", "origin_cover", "profile", "logo")
    private val SKIP_PATH = listOf("author", "user", "avatar", "owner", "music_info", "musicinfo")

    private class Hit(val url: String, val score: Int)

    /** Semua kandidat video/audio terurut dari terbaik (hdplay > play > ...); duplikat dibuang. Berwatermark paling akhir. */
    fun pickAll(json: JSONObject, origin: String, audioOnly: Boolean): List<String> {
        val hits = ArrayList<Hit>()
        walk(json, "", origin, audioOnly, hits, 0)
        return hits.filter { it.score > 0 }.sortedByDescending { it.score }.map { it.url }.distinct()
    }

    fun pick(json: JSONObject, origin: String, audioOnly: Boolean): PickedMedia? {
        pickAll(json, origin, audioOnly).firstOrNull()?.let { return PickedMedia(it) }
        // Slideshow/foto: tak ada video -> ambil foto pertama.
        val images = findImages(json)
        if (images.isNotEmpty()) return PickedMedia(images[0], "slideshow: mengambil 1 dari ${images.size} foto")
        return null
    }

    /** Foto slideshow (urutan asli) dari bentuk JSON yang umum: `images`, `image_urls`, `photos`, `pictures`. */
    fun images(json: JSONObject): List<String> = findImages(json)

    private fun findImages(o: Any?, depth: Int = 0): List<String> {
        if (depth > 4 || o !is JSONObject) return emptyList()
        for (k in listOf("images", "image_urls", "photos", "pictures")) {
            val a = o.optJSONArray(k) ?: continue
            val out = ArrayList<String>()
            for (i in 0 until a.length()) {
                val v = a.opt(i)
                val s = when (v) { is String -> v; is JSONObject -> v.optString("url").ifEmpty { v.optString("src") }; else -> "" }
                if (s.startsWith("https://")) out += s
            }
            if (out.isNotEmpty()) return out
        }
        for (k in listOf("data", "result", "response")) o.optJSONObject(k)?.let { r -> findImages(r, depth + 1).takeIf { it.isNotEmpty() }?.let { return it } }
        return emptyList()
    }

    private fun walk(node: Any?, path: String, origin: String, audioOnly: Boolean, out: MutableList<Hit>, depth: Int) {
        if (depth > 6) return
        when (node) {
            is JSONObject -> node.keys().forEach { k -> walk(node.opt(k), if (path.isEmpty()) k else "$path.$k", origin, audioOnly, out, depth + 1) }
            is JSONArray -> for (i in 0 until minOf(node.length(), 20)) walk(node.opt(i), path, origin, audioOnly, out, depth + 1)
            is String -> {
                val key = path.substringAfterLast('.').lowercase()
                val full = path.lowercase()
                val url = when {
                    node.startsWith("https://") -> node
                    node.startsWith("/") && key in RELATIVE_OK -> origin.trimEnd('/') + node
                    else -> return
                }
                if (UrlRules.validate(url) != null) return
                out += Hit(url, score(key, full, audioOnly))
            }
        }
    }

    internal fun score(key: String, path: String, audioOnly: Boolean): Int {
        val isAudio = key.contains("music") || key.contains("audio") || key.contains("mp3")
        if (SKIP_KEYS.any { key.contains(it) } || SKIP_PATH.any { path.contains(it) } && !isAudio) return 0
        if (audioOnly) return if (isAudio) 100 else 0
        if (isAudio) return 0
        return when {
            key == "hdplay" || key.contains("nowm") || key.contains("no_watermark") || key.contains("nowatermark") ||
                key.contains("without_watermark") -> 100
            key == "play" || key == "play_url" -> 90
            key.contains("hd") -> 80
            key == "video" || key == "video_url" || key == "videourl" || key.startsWith("download") || key == "dl" -> 70
            key == "url" || key == "link" || key == "src" -> 50
            key == "wmplay" || key.contains("watermark") || key == "wm" -> 15 // berwatermark: hanya jika tak ada pilihan lain
            else -> 0
        }
    }
}
