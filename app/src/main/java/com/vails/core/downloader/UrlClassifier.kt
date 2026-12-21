package com.vails.core.downloader

import java.net.URI
import java.net.URISyntaxException

/** Hasil klasifikasi tautan. Dipakai ProviderRegistry/provider untuk memilih jalur resolusi. */
sealed class UrlKind {
    /** Tautan TikTok (video, foto/slideshow, atau shortlink vm/vt/www.tiktok.com/t/). */
    object TikTok : UrlKind()

    /** Platform sosial lain (IG, Pinterest, YouTube, X, FB, dst.) -> endpoint yang diatur pengguna. */
    data class SocialConfigurable(val platform: String) : UrlKind()

    /** Berkas langsung (ekstensi dikenal) atau tautan GitHub (release/raw/archive/manifest). */
    data class DirectOrGitHub(val isGitHub: Boolean) : UrlKind()

    data class Unsupported(val reason: String) : UrlKind()
}

/** Tautan sudah dibersihkan + jenisnya. [original] dipertahankan untuk log/diagnostik. */
data class ClassifiedUrl(val original: String, val url: String, val kind: UrlKind, val wasShortlink: Boolean)

/**
 * Tahap 1 rantai Downloader: normalisasi + klasifikasi. Murni (tanpa Android, tanpa jaringan) agar bisa diuji di JVM.
 * Expand shortlink memakai fungsi injeksi [expand] (mis. HEAD tanpa redirect di HttpTransport) dan boleh gagal
 * (mengembalikan null) — tautan pendek tetap dikirim apa adanya ke API yang biasanya bisa meng-expand sendiri.
 */
object UrlClassifier {

    /** Parameter pelacak yang dibuang. Parameter fungsional (mis. `v=` YouTube, `t=`) sengaja tidak disentuh. */
    private val TRACKING_EXACT = setOf(
        "fbclid", "gclid", "igshid", "igsh", "mc_cid", "mc_eid", "si", "feature", "ref", "ref_src", "ref_url",
        "_r", "_t", "is_copy_url", "is_from_webapp", "sender_device", "sender_web_id", "web_id", "share_app_id",
        "share_author_id", "share_link_id", "share_item_id", "social_sharing", "source", "checksum",
        "tt_from", "u_code", "user_id", "utm_campaign", "utm_content", "utm_medium", "utm_source", "utm_term",
        "timestamp", "share_app_name", "sec_user_id", "sec_uid", "_d", "enter_from", "enter_method",
    )
    private val TRACKING_PREFIX = listOf("utm_", "share_", "sender_")

    private val TIKTOK_SHORT_HOSTS = setOf("vm.tiktok.com", "vt.tiktok.com", "vn.tiktok.com", "m.tiktok.com")
    private val TIKTOK_HOSTS = setOf("tiktok.com", "www.tiktok.com", "m.tiktok.com", "vm.tiktok.com", "vt.tiktok.com", "vn.tiktok.com", "tiktokv.com")
    private val GITHUB_HOSTS = setOf(
        "github.com", "www.github.com", "raw.githubusercontent.com", "objects.githubusercontent.com",
        "release-assets.githubusercontent.com", "codeload.github.com", "gist.githubusercontent.com",
    )

    private val SOCIAL: Map<String, String> = mapOf(
        "instagram.com" to "Instagram", "pinterest.com" to "Pinterest", "pin.it" to "Pinterest",
        "youtube.com" to "YouTube", "youtu.be" to "YouTube", "music.youtube.com" to "YouTube",
        "twitter.com" to "X", "x.com" to "X", "facebook.com" to "Facebook", "fb.watch" to "Facebook",
        "fb.com" to "Facebook", "threads.net" to "Threads", "reddit.com" to "Reddit", "redd.it" to "Reddit",
        "soundcloud.com" to "SoundCloud", "vimeo.com" to "Vimeo", "twitch.tv" to "Twitch", "bilibili.com" to "Bilibili",
        "snapchat.com" to "Snapchat", "tumblr.com" to "Tumblr", "dailymotion.com" to "Dailymotion",
        "spotify.com" to "Spotify", "capcut.com" to "CapCut", "likee.video" to "Likee",
        "threads.com" to "Threads", "instagr.am" to "Instagram", "ddinstagram.com" to "Instagram",
        "douyin.com" to "Douyin", "iesdouyin.com" to "Douyin", "kuaishou.com" to "Kuaishou", "xiaohongshu.com" to "Xiaohongshu",
        "xhslink.com" to "Xiaohongshu", "snackvideo.com" to "SnackVideo", "icocofun.com" to "Cocofun",
    )

    /**
     * Ambil URL pertama dari teks yang ditempel (WA/IG sering membawa teks + emoji), tambahkan https:// bila
     * hanya host (mis. `vt.tiktok.com/ZS…`), buang spasi/tanda baca di ujung. null bila tak ada tautan.
     */
    fun extractUrl(raw: String): String? {
        val m = Regex("""(?i)\b((?:https?://)?(?:[a-z0-9-]+\.)+[a-z]{2,}(?:/[^\s<>"']*)?)""").find(raw.trim()) ?: return null
        var u = m.groupValues[1].trimEnd('.', ',', ')', ']', '!', '?', ';', ':')
        if (!u.startsWith("http", ignoreCase = true)) u = "https://$u"
        if (u.startsWith("http://", ignoreCase = true)) u = "https://" + u.substring(7) // downloader hanya https
        return u
    }

    /** Buang parameter pelacak + fragmen kosong, host huruf kecil, hilangkan port 443. Tidak mengubah path. */
    fun clean(raw: String): String {
        val url = extractUrl(raw) ?: return raw.trim()
        val frag = if ('#' in url) "#" + url.substringAfter('#') else ""
        val noFrag = url.substringBefore('#')
        val base = noFrag.substringBefore('?')
        val query = if ('?' in noFrag) noFrag.substringAfter('?') else ""
        val kept = query.split('&').filter { it.isNotEmpty() }.filterNot { isTracking(it.substringBefore('=')) }
        val rebuilt = if (kept.isEmpty()) base else base + "?" + kept.joinToString("&")
        return UrlRules.normalize(rebuilt) + frag.takeIf { it.length > 1 }.orEmpty()
    }

    private fun isTracking(key: String): Boolean {
        val k = key.lowercase()
        return k in TRACKING_EXACT || TRACKING_PREFIX.any { k.startsWith(it) }
    }

    fun hostOf(url: String): String? = try {
        URI(UrlRules.withoutFragment(url).trim()).host?.lowercase()
    } catch (e: URISyntaxException) {
        null
    }

    private fun matches(host: String, domain: String) = host == domain || host.endsWith(".$domain")

    fun isTikTokShortlink(url: String): Boolean {
        val host = hostOf(url) ?: return false
        if (host in TIKTOK_SHORT_HOSTS && host != "m.tiktok.com") return true
        val path = try { URI(UrlRules.withoutFragment(url)).path.orEmpty() } catch (e: URISyntaxException) { "" }
        return host.endsWith("tiktok.com") && path.startsWith("/t/")
    }

    /** Klasifikasi tanpa jaringan. [url] sebaiknya sudah lewat [clean]. */
    fun classify(url: String): UrlKind {
        UrlRules.validate(UrlRules.withoutFragment(url))?.let { return UrlKind.Unsupported(it) }
        val host = hostOf(url) ?: return UrlKind.Unsupported("URL tidak punya host")
        if (host in TIKTOK_HOSTS || host.endsWith(".tiktok.com")) return UrlKind.TikTok
        if (host in GITHUB_HOSTS) return UrlKind.DirectOrGitHub(isGitHub = true)
        SOCIAL.entries.firstOrNull { matches(host, it.key) }?.let { return UrlKind.SocialConfigurable(it.value) }
        if (UrlRules.hasDirectFileExtension(url)) return UrlKind.DirectOrGitHub(isGitHub = false)
        // Situs tak dikenal tanpa ekstensi: tetap boleh dicoba lewat API yang diatur pengguna.
        return UrlKind.SocialConfigurable(host)
    }

    /**
     * Pipeline lengkap: clean -> (expand bila shortlink TikTok) -> clean lagi -> classify.
     * [expand] menerima URL pendek dan mengembalikan URL tujuan (atau null bila gagal/offline).
     */
    fun prepare(raw: String, expand: ((String) -> String?)? = null): ClassifiedUrl {
        val cleaned = clean(raw)
        var current = cleaned
        var short = false
        if (isTikTokShortlink(cleaned)) {
            short = true
            val target = expand?.let { runCatching { it(cleaned) }.getOrNull() }
            if (!target.isNullOrBlank() && UrlRules.validate(UrlRules.withoutFragment(target)) == null) current = clean(target)
        }
        current = canonicalize(current)
        return ClassifiedUrl(raw, current, classify(current), short)
    }

    private val YT_ID = Regex("^[A-Za-z0-9_-]{6,15}$")

    /**
     * Samakan bentuk tautan YouTube agar API/endpoint (Cobalt, tioo, dst.) selalu menerima `watch?v=ID`:
     * `youtu.be/ID`, `/shorts/ID`, `/live/ID`, `/embed/ID` dan host `m.`/`music.` -> `https://www.youtube.com/watch?v=ID`.
     * Hanya parameter `t=` dan `list=` yang dipertahankan. Selain YouTube dikembalikan apa adanya.
     */
    fun canonicalize(url: String): String {
        val host = hostOf(url) ?: return url
        val isShort = host == "youtu.be"
        if (!isShort && !matches(host, "youtube.com")) return url
        val uri = try { URI(UrlRules.withoutFragment(url).trim()) } catch (e: URISyntaxException) { return url }
        val path = uri.path.orEmpty()
        val query = uri.rawQuery.orEmpty().split('&').filter { it.isNotEmpty() }
        val id: String? = when {
            isShort -> path.trim('/').substringBefore('/')
            path.startsWith("/shorts/") || path.startsWith("/live/") || path.startsWith("/embed/") -> path.split('/').getOrNull(2)
            path == "/watch" -> query.firstOrNull { it.startsWith("v=") }?.substringAfter('=')
            else -> null
        }
        if (id.isNullOrEmpty() || !YT_ID.matches(id)) return url
        val extra = query.filter { it.startsWith("t=") || it.startsWith("list=") }
        return "https://www.youtube.com/watch?v=$id" + extra.joinToString("") { "&$it" }
    }

    /** ID video TikTok (angka panjang) dari `/video/<id>` atau `/photo/<id>`; null untuk shortlink/profil. */
    fun tiktokVideoId(url: String): String? =
        Regex("""/(?:video|photo)/(\d{8,25})""").find(url)?.groupValues?.get(1)
}
