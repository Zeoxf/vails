package com.vails.core.downloader.provider

import com.vails.core.downloader.UrlRules
import com.vails.core.downloader.registry.HostPolicy
import org.json.JSONArray
import org.json.JSONObject

/**
 * Ekstraktor media generik yang sadar-jenis (video/foto/audio) dan sadar-carousel untuk JSON API pihak ketiga yang
 * bentuknya tidak seragam. Murni (org.json) → diuji di JVM.
 *
 * Aturan ringkas:
 *  1. Setiap string URL jadi "hit" dengan jenis (dari ekstensi → nama kunci), skor, dan "slot".
 *  2. Slot = elemen array-objek (satu elemen carousel) atau elemen array-string berisi foto. Selain itu semua hit satu dokumen
 *     berbagi satu slot (varian/alternatif dari media yang sama). Array objek berisi varian kualitas (kunci quality/resolution/…)
 *     digabung jadi satu slot supaya video yang sama tidak terunduh dua kali.
 *  3. Tiap slot menghasilkan satu item: video terbaik › foto › audio; hit lain sejenis menjadi `alternates`.
 *  4. Audio yang hanya pendamping (musik slideshow) dibuang kecuali diminta; URL halaman postingan (bukan berkas) dibuang.
 */
object MediaItemExtractor {
    private val VIDEO_EXT = setOf("mp4", "m4v", "mov", "webm", "mkv")
    private val PHOTO_EXT = setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "avif")
    private val AUDIO_EXT = setOf("mp3", "m4a", "aac", "ogg", "wav", "opus")
    private val BLOCKED_EXT = setOf("m3u8", "mpd", "html", "htm", "json", "php", "js", "css", "txt", "xml")
    private val SKIP_KEYS = listOf("cover", "avatar", "thumb", "poster", "icon", "dynamic", "profile", "logo", "preview", "banner", "sprite")
    private val SKIP_SEGMENTS = setOf("author", "user", "avatar", "owner", "profile", "music_info", "musicinfo", "creator")
    private val RELATIVE_OK = setOf("play", "hdplay", "wmplay", "music", "download", "video")
    private val QUALITY_KEYS = setOf("quality", "resolution", "res", "label", "format", "bitrate", "height", "width", "qualitylabel")
    private val PAGE_HOSTS = setOf(
        "instagram.com", "www.instagram.com", "x.com", "twitter.com", "mobile.twitter.com", "www.twitter.com", "tiktok.com", "www.tiktok.com",
        "m.tiktok.com", "vm.tiktok.com", "vt.tiktok.com", "pinterest.com", "www.pinterest.com", "pin.it", "youtube.com", "www.youtube.com",
        "m.youtube.com", "youtu.be", "facebook.com", "www.facebook.com", "m.facebook.com", "fb.watch", "threads.net", "www.threads.net",
        "threads.com", "www.threads.com", "soundcloud.com", "open.spotify.com", "reddit.com", "www.reddit.com",
    )

    private class Hit(val url: String, val key: String, val path: String, val kind: MediaKind?, val score: Int, val slot: String)

    class Result(val items: List<MediaItem>, val audio: List<MediaItem>)

    /**
     * @param requestUrl tautan asli (untuk membuang hit yang hanya mengulang halaman postingan)
     * @param audioOnly  hanya audio; item video/foto diabaikan
     */
    fun extract(json: JSONObject, origin: String, requestUrl: String, audioOnly: Boolean): Result {
        val hits = ArrayList<Hit>()
        walk(json, "", "", origin, requestUrl, hits, 0)

        // Kelompokkan per slot (urutan kemunculan pertama dipertahankan).
        val slots = LinkedHashMap<String, MutableList<Hit>>()
        hits.forEach { slots.getOrPut(it.slot) { ArrayList() } += it }

        val media = ArrayList<MediaItem>()
        val audio = ArrayList<MediaItem>()
        for ((_, hs) in slots) {
            val vids = hs.filter { it.kind == MediaKind.VIDEO || it.kind == null }.sortedByDescending { it.score }
            val photos = hs.filter { it.kind == MediaKind.PHOTO }.sortedByDescending { it.score }
            val auds = hs.filter { it.kind == MediaKind.AUDIO }.sortedByDescending { it.score }
            when {
                vids.isNotEmpty() -> media += item(MediaKind.VIDEO, vids)
                photos.isNotEmpty() -> media += item(MediaKind.PHOTO, photos)
                auds.isNotEmpty() -> audio += item(MediaKind.AUDIO, auds)
            }
            // Slot berisi video/foto sekaligus audio (mis. tikwm: play + music) → audio tetap tersedia sebagai pendamping.
            if ((vids.isNotEmpty() || photos.isNotEmpty()) && auds.isNotEmpty()) audio += item(MediaKind.AUDIO, auds)
        }
        val m = dedupe(media)
        val a = dedupe(audio)
        return if (audioOnly) Result(emptyList(), a) else Result(m, a)
    }

    private fun item(kind: MediaKind, hs: List<Hit>): MediaItem {
        val urls = hs.map { it.url }.distinct()
        // Berwatermark selalu terakhir di antara alternatif.
        val ordered = urls.sortedBy { u -> if (hs.first { it.url == u }.score <= 15) 1 else 0 }
        return MediaItem(kind, ordered.first(), ordered.drop(1).take(3))
    }

    private fun dedupe(items: List<MediaItem>): List<MediaItem> {
        val seen = HashSet<String>()
        return items.filter { seen.add(it.url) }
    }

    // ------------------------------------------------------------------ penelusuran

    private fun walk(node: Any?, path: String, slot: String, origin: String, req: String, out: MutableList<Hit>, depth: Int) {
        if (depth > 8) return
        when (node) {
            is JSONObject -> node.keys().forEach { k -> walk(node.opt(k), if (path.isEmpty()) k else "$path.$k", slot, origin, req, out, depth + 1) }
            is JSONArray -> {
                val n = minOf(node.length(), 50)
                val key = path.substringAfterLast('.').lowercase()
                val elems = (0 until n).map { node.opt(it) }
                val separate = when {
                    elems.isEmpty() -> false
                    elems.all { it is String } -> {
                        val strs = elems.map { it as String }
                        strs.size > 1 && strs.all { isPhotoLike(it, key) }          // daftar foto = carousel; daftar video = alternatif
                    }
                    elems.all { it is JSONObject } -> elems.size > 1 && !isVariantArray(elems.map { it as JSONObject })
                    else -> true
                }
                elems.forEachIndexed { i, e -> walk(e, path, if (separate) "$slot/$path[$i]" else slot, origin, req, out, depth + 1) }
            }
            is String -> record(node, path, slot, origin, req, out)
        }
    }

    private fun isPhotoLike(url: String, key: String): Boolean {
        val ext = UrlRules.extensionOf(url)
        if (ext in PHOTO_EXT) return true
        if (ext in VIDEO_EXT || ext in AUDIO_EXT) return false
        return listOf("image", "img", "photo", "pic").any { key.contains(it) }
    }

    private fun isVariantArray(objs: List<JSONObject>): Boolean =
        objs.all { o -> o.keys().asSequence().any { it.lowercase() in QUALITY_KEYS } } &&
            objs.all { o -> o.keys().asSequence().any { k -> (o.opt(k) as? String)?.let { UrlRules.extensionOf(it) in VIDEO_EXT } == true } }

    private fun record(s: String, path: String, slot: String, origin: String, req: String, out: MutableList<Hit>) {
        val key = path.substringAfterLast('.').substringBefore('[').lowercase()
        val url = when {
            s.startsWith("https://") -> s
            s.startsWith("/") && key in RELATIVE_OK -> origin.trimEnd('/') + s
            else -> return
        }
        if (UrlRules.validate(url) != null) return
        val host = runCatching { java.net.URI(url).host }.getOrNull() ?: return
        if (HostPolicy.literalHostError(host) != null) return          // IP literal / host internal tidak pernah jadi media
        val segments = path.lowercase().split('.').map { it.substringBefore('[') }
        if (SKIP_KEYS.any { key.contains(it) }) return
        val ext = UrlRules.extensionOf(url)
        if (ext in BLOCKED_EXT) return
        val kind = kindOf(ext, key)
        if (kind != MediaKind.AUDIO && segments.dropLast(1).any { it in SKIP_SEGMENTS }) return
        if (ext.isEmpty() && isPageUrl(url, req)) return
        val sc = score(key, path.lowercase(), url, kind)
        if (sc <= 0) return
        out += Hit(url, key, path, kind, sc, slot)
    }

    private fun kindOf(ext: String, key: String): MediaKind? = when {
        ext in VIDEO_EXT -> MediaKind.VIDEO
        ext in PHOTO_EXT -> MediaKind.PHOTO
        ext in AUDIO_EXT -> MediaKind.AUDIO
        listOf("audio", "music", "mp3", "sound").any { key.contains(it) } -> MediaKind.AUDIO
        listOf("image", "img", "photo", "pic", "jpg", "png").any { key.contains(it) } -> MediaKind.PHOTO
        listOf("video", "play", "mp4", "nowm", "stream", "hdplay").any { key.contains(it) } -> MediaKind.VIDEO
        else -> null
    }

    internal fun isPageUrl(url: String, requestUrl: String): Boolean {
        val u = runCatching { java.net.URI(url) }.getOrNull() ?: return true
        val host = u.host?.lowercase() ?: return true
        if (UrlRules.normalize(url.substringBefore('#')) == UrlRules.normalize(requestUrl.substringBefore('#'))) return true
        if (host in PAGE_HOSTS) return true
        val p = u.path.orEmpty()
        return Regex("/(status(es)?/\\d+|(p|reel|reels|tv)/[A-Za-z0-9_-]{5,}/?|pin/[\\w-]*\\d+/?|@[^/]+/(video|photo|post)/[\\w-]+/?)$").containsMatchIn(p)
    }

    internal fun score(key: String, path: String, url: String, kind: MediaKind?): Int {
        val isWm = key == "wmplay" || key.contains("watermark") || key == "wm"
        val res = Regex("(\\d{3,4})(?:p\\b|x\\b|w\\b)|v_(\\d{3,4})p|/(\\d{3,4})x/").find(path + " " + url.lowercase())
            ?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.toIntOrNull()
        return when (kind) {
            MediaKind.AUDIO -> if (key.contains("music") || key.contains("audio") || key.contains("mp3")) 100 else 60
            MediaKind.PHOTO -> when {
                path.contains("orig") || key.contains("original") || path.contains("full") || path.contains("large") || key.contains("hd") -> 90
                res != null -> 40 + minOf(res, 2000) / 50
                path.contains("small") || path.contains("medium") || path.contains("mini") -> 30
                else -> 50
            }
            else -> when {
                isWm -> 15
                key == "hdplay" || key.contains("nowm") || key.contains("no_watermark") || key.contains("nowatermark") || key.contains("without_watermark") -> 100
                key == "play" || key == "play_url" -> 90
                key.contains("hd") -> 80
                res != null -> 50 + minOf(res, 2160) / 40
                key == "video" || key == "video_url" || key == "videourl" || key.startsWith("download") || key == "dl" -> 70
                key == "url" || key == "link" || key == "src" -> if (kind == null) 45 else 55
                kind == MediaKind.VIDEO -> 60
                else -> 0
            }
        }
    }
}

/** Metadata (judul/caption/penulis) dari JSON bebas-bentuk. Mencari BFS ≤ 4 tingkat; yang lebih dangkal menang. */
object MetaExtractor {
    private val TITLE = listOf("title", "video_title", "name_title")
    private val CAPTION = listOf("caption", "desc", "description", "text", "full_text", "content", "message")
    private val AUTHOR = listOf("author", "uploader", "owner", "creator", "channel", "user", "username", "screen_name", "unique_id", "author_name", "authorname", "nickname")
    private val HANDLE_KEYS = listOf("unique_id", "username", "screen_name", "handle", "user_name", "uniqueid")
    private val NAME_KEYS = listOf("nickname", "name", "display_name", "full_name", "title")
    private val HANDLE = Regex("^@?[A-Za-z0-9_.]{2,40}$")

    fun extract(json: JSONObject, requestUrl: String, platform: String?): MediaMeta {
        val level = ArrayList<JSONObject>().apply { add(json) }
        val queue = ArrayList<JSONObject>()
        var title: String? = null
        var caption: String? = null
        var author: String? = null
        var depth = 0
        var current: List<JSONObject> = level
        while (current.isNotEmpty() && depth <= 4) {
            queue.clear()
            for (o in current) {
                if (title == null) title = firstString(o, TITLE, 200)
                if (caption == null) caption = firstString(o, CAPTION, 2000)
                if (author == null) author = authorOf(o)
                o.keys().forEach { k ->
                    when (val v = o.opt(k)) {
                        is JSONObject -> if (k.lowercase() !in setOf("author", "user", "owner", "music_info", "creator")) queue += v
                        is JSONArray -> if (v.length() > 0) (v.opt(0) as? JSONObject)?.let { queue += it }
                    }
                }
            }
            current = ArrayList(queue)
            depth++
        }
        if (title == null && caption != null) title = caption!!.lineSequence().first().take(80).trim().ifEmpty { null }
        if (caption == title) caption = null.takeIf { (title?.length ?: 0) <= 80 } ?: caption
        return MediaMeta(title, caption, author, requestUrl.substringBefore('#'), platform)
    }

    private fun firstString(o: JSONObject, keys: List<String>, max: Int): String? {
        for (k in keys) {
            val real = o.keys().asSequence().firstOrNull { it.equals(k, ignoreCase = true) } ?: continue
            ResponseText.clean(o.opt(real) as? String, max)?.let { return it }
        }
        return null
    }

    private fun authorOf(o: JSONObject): String? {
        for (k in AUTHOR) {
            val real = o.keys().asSequence().firstOrNull { it.equals(k, ignoreCase = true) } ?: continue
            when (val v = o.opt(real)) {
                is String -> ResponseText.clean(v, 80)?.let { return format(it) }
                is JSONObject -> {
                    for (h in HANDLE_KEYS) ResponseText.clean(v.optString(h, ""), 80)?.let { return format(it) }
                    for (n in NAME_KEYS) ResponseText.clean(v.optString(n, ""), 80)?.let { return format(it) }
                }
            }
        }
        return null
    }

    private fun format(s: String): String = if (HANDLE.matches(s)) "@" + s.removePrefix("@") else s
}
