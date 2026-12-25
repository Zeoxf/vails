package com.vails.core.downloader.provider

import com.vails.core.downloader.UrlRules
import com.vails.core.downloader.registry.HostPolicy
import org.json.JSONException
import org.json.JSONObject

/**
 * Adapter `COBALT_V1`: respons `tunnel|redirect` (satu berkas) dan `picker` (carousel: video/foto/gif + audio pendamping).
 * Galat dipetakan lewat [ConfigurableApiProvider.mapError] agar pesan konsisten dengan provider lama.
 */
object CobaltV1Adapter {
    private val AUDIO_EXT = setOf("mp3", "m4a", "aac", "ogg", "wav", "opus")
    private val PHOTO_EXT = setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "avif")

    fun parse(code: Int, body: ByteArray, location: String?, retryAfterMs: Long?, requestUrl: String, platform: String, audioOnly: Boolean): AdapterResult {
        val json = try {
            JSONObject(String(body, Charsets.UTF_8))
        } catch (e: JSONException) {
            return convert(ConfigurableApiProvider.parseResponse(code, body, location, retryAfterMs))
        }
        return when (json.optString("status", "")) {
            "tunnel", "redirect", "stream", "success" -> single(json, requestUrl, platform, audioOnly)
            "picker" -> picker(json, requestUrl, platform, audioOnly)
            else -> convert(ConfigurableApiProvider.parseResponse(code, body, location, retryAfterMs))
        }
    }

    private fun okUrl(u: String): String? {
        val t = u.trim()
        if (t.isEmpty() || UrlRules.validate(t) != null) return null
        val host = runCatching { java.net.URI(t).host }.getOrNull() ?: return null
        return t.takeIf { HostPolicy.literalHostError(host) == null }
    }

    private fun kindOf(url: String, filename: String?, audioOnly: Boolean): MediaKind {
        val ext = UrlRules.extensionOf(filename ?: "x.${UrlRules.extensionOf(url)}")
        return when {
            audioOnly || ext in AUDIO_EXT -> MediaKind.AUDIO
            ext in PHOTO_EXT -> MediaKind.PHOTO
            else -> MediaKind.VIDEO
        }
    }

    private fun metaFrom(filename: String?, requestUrl: String, platform: String) =
        MediaMeta(title = ResponseText.clean(filename?.substringBeforeLast('.'), 120), sourceUrl = requestUrl.substringBefore('#'), platform = platform)

    private fun single(json: JSONObject, requestUrl: String, platform: String, audioOnly: Boolean): AdapterResult {
        val raw = json.optString("url", "")
        if (raw.isBlank()) return AdapterResult.Failed("API sukses tetapi tidak mengembalikan URL", false)
        val url = okUrl(raw) ?: return AdapterResult.Failed("URL dari API ditolak (bukan https publik)", false)
        val fn = json.optString("filename", "").ifEmpty { null }
        return AdapterResult.Media(ExtractedMedia(listOf(MediaItem(kindOf(url, fn, audioOnly), url, label = fn)), metaFrom(fn, requestUrl, platform)))
    }

    private fun picker(json: JSONObject, requestUrl: String, platform: String, audioOnly: Boolean): AdapterResult {
        val arr = json.optJSONArray("picker")
        val items = ArrayList<MediaItem>()
        if (arr != null) for (i in 0 until minOf(arr.length(), 50)) {
            val o = arr.optJSONObject(i) ?: continue
            val url = okUrl(o.optString("url", "")) ?: continue
            val kind = when (o.optString("type", "")) {
                "photo" -> MediaKind.PHOTO
                "video", "gif" -> MediaKind.VIDEO
                else -> kindOf(url, null, false)
            }
            items += MediaItem(kind, url)
        }
        val audioUrl = okUrl(json.optString("audio", ""))
        val audio = audioUrl?.let { MediaItem(MediaKind.AUDIO, it, label = json.optString("audioFilename", "").ifEmpty { null }) }
        val meta = metaFrom(json.optString("audioFilename", "").ifEmpty { null }, requestUrl, platform).copy(title = null)
        if (audioOnly) {
            return audio?.let { AdapterResult.Media(ExtractedMedia(listOf(it), meta)) }
                ?: AdapterResult.Unsupported("picker tidak memuat audio")
        }
        if (items.isEmpty() && audio == null) return AdapterResult.Unsupported("API mengembalikan pilihan (picker) kosong")
        val list = if (items.isNotEmpty()) items + listOfNotNull(audio) else listOf(audio!!)
        return AdapterResult.Media(ExtractedMedia(list, meta, "picker: ${items.size.coerceAtLeast(1)} item"))
    }

    private fun convert(r: ResolveResult): AdapterResult = when (r) {
        is ResolveResult.Resolved -> AdapterResult.Media(ExtractedMedia(listOf(MediaItem(MediaKind.VIDEO, r.url)), MediaMeta()))
        is ResolveResult.Unsupported -> AdapterResult.Unsupported(r.reason)
        is ResolveResult.Failed -> AdapterResult.Failed(r.message, r.retryable, r.retryAfterMs, rateLimited = ResponseText.isRateLimit(r.message))
        ResolveResult.Interrupted -> AdapterResult.Failed("dibatalkan", false)
    }
}
