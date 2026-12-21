package com.vails.core.downloader.provider

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

/** Adapter `GENERIC_JSON_MEDIA`: respons JSON bentuk bebas → [ExtractedMedia] lewat [MediaItemExtractor]/[MetaExtractor]. */
object GenericJsonAdapter {

    fun parse(code: Int, body: ByteArray, retryAfterMs: Long?, origin: String, requestUrl: String, platform: String, audioOnly: Boolean): AdapterResult {
        if (code == 429) return AdapterResult.Failed("dibatasi server (HTTP 429)", true, retryAfterMs, rateLimited = true)
        if (code >= 500) return AdapterResult.Failed("server bermasalah (HTTP $code)", true, retryAfterMs)
        if (code in 300..399) return AdapterResult.Failed("endpoint mengalihkan permintaan (HTTP $code)", false)
        if (code == 401 || code == 403) return AdapterResult.Failed("ditolak server (HTTP $code) — mungkin butuh API key", false)
        if (code == 404) return AdapterResult.Failed("endpoint tidak ditemukan (HTTP 404) — mungkin sudah mati", false)

        val text = String(body, Charsets.UTF_8).trim()
        val json: JSONObject = try {
            when (val v = JSONTokener(text).nextValue()) {
                is JSONObject -> v
                is JSONArray -> JSONObject().put("result", v)    // beberapa API (mis. igdl) mengembalikan array di akar
                else -> return AdapterResult.Failed("respons bukan JSON (HTTP $code)", false)
            }
        } catch (e: JSONException) {
            return AdapterResult.Failed("respons bukan JSON (HTTP $code)", false)
        }

        val r = MediaItemExtractor.extract(json, origin, requestUrl, audioOnly)
        val items = if (audioOnly) r.audio.take(1) else r.items
        if (items.isNotEmpty() || r.audio.isNotEmpty() && !audioOnly) {
            val meta = MetaExtractor.extract(json, requestUrl, platform)
            val main = if (items.isNotEmpty()) items else r.audio.take(1)
            val note = if (main.size > 1) "carousel: ${main.size} item" else null
            return AdapterResult.Media(ExtractedMedia(main + audioCompanion(items, r), meta, note))
        }
        val msg = listOf("msg", "message", "error", "detail").firstNotNullOfOrNull { k -> json.optString(k, "").trim().ifEmpty { null } } ?: ""
        return when {
            ResponseText.isRateLimit(msg) -> AdapterResult.Failed(msg.take(120), true, retryAfterMs, rateLimited = true)
            msg.isNotEmpty() -> AdapterResult.Unsupported(msg.take(120))
            code >= 400 -> AdapterResult.Failed("HTTP $code", false)
            else -> AdapterResult.Unsupported("respons tidak berisi URL media")
        }
    }

    /** Audio pendamping disertakan di belakang daftar; pemanggil memutuskan memakainya atau tidak menurut [PickerMode]. */
    private fun audioCompanion(main: List<MediaItem>, r: MediaItemExtractor.Result): List<MediaItem> =
        if (main.isNotEmpty() && main.first().kind != MediaKind.AUDIO) r.audio.take(1) else emptyList()
}
