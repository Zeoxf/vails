package com.vails.contract

import org.json.JSONArray
import org.json.JSONObject

/** Serialisasi JSON ringan untuk [MediaAsset] & [MediaNote] (org.json bawaan Android). Toleran pada field hilang. */
object MediaJson {

    fun toJson(a: MediaAsset): JSONObject = JSONObject().apply {
        put("id", a.id)
        put("uri", a.uri)
        put("mimeType", a.mimeType)
        put("kind", a.kind.name)
        put("title", a.title)
        put("caption", a.caption)
        a.sourceUrl?.let { put("sourceUrl", it) }
        a.providerUsed?.let { put("providerUsed", it) }
        a.sha256?.let { put("sha256", it) }
        put("durationMs", a.durationMs)
        put("sizeBytes", a.sizeBytes)
        put("capturedAt", a.capturedAt)
        a.clipInMs?.let { put("clipInMs", it) }
        a.clipOutMs?.let { put("clipOutMs", it) }
    }

    /** null bila id/uri hilang atau nilai tidak valid. */
    fun assetFrom(o: JSONObject): MediaAsset? = try {
        val id = o.optString("id")
        val uri = o.optString("uri")
        if (id.isBlank() || uri.isBlank()) null else {
            val mime = o.optString("mimeType", "application/octet-stream")
            val kind = AssetKind.fromName(o.optString("kind")) ?: AssetKind.fromMime(mime)
            if (kind == null) null else MediaAsset(
                id = id,
                uri = uri,
                mimeType = mime,
                kind = kind,
                title = o.optString("title", id),
                caption = o.optString("caption", ""),
                sourceUrl = o.optStringOrNull("sourceUrl"),
                providerUsed = o.optStringOrNull("providerUsed"),
                sha256 = o.optStringOrNull("sha256"),
                durationMs = o.optLong("durationMs", 0L),
                sizeBytes = o.optLong("sizeBytes", 0L),
                capturedAt = o.optLong("capturedAt", 0L),
                clipInMs = if (o.has("clipInMs")) o.optLong("clipInMs") else null,
                clipOutMs = if (o.has("clipOutMs")) o.optLong("clipOutMs") else null,
            )
        }
    } catch (e: IllegalArgumentException) {
        null
    }

    fun toJson(n: MediaNote): JSONObject = JSONObject().apply {
        put("noteId", n.noteId)
        n.targetAssetId?.let { put("targetAssetId", it) }
        n.targetSourceUrl?.let { put("targetSourceUrl", it) }
        put("title", n.title)
        put("bodyMd", n.bodyMd)
        put("tags", JSONArray(n.tags))
        n.templateId?.let { put("templateId", it) }
        n.timestampMs?.let { put("timestampMs", it) }
        put("updatedAt", n.updatedAt)
        put("isPrivate", n.isPrivate)
    }

    fun noteFrom(o: JSONObject): MediaNote? = try {
        val id = o.optString("noteId")
        if (id.isBlank()) null else MediaNote(
            noteId = id,
            targetAssetId = o.optStringOrNull("targetAssetId"),
            targetSourceUrl = o.optStringOrNull("targetSourceUrl"),
            title = o.optString("title", ""),
            bodyMd = o.optString("bodyMd", ""),
            tags = o.optJSONArray("tags")?.let { arr ->
                (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
            } ?: emptyList(),
            templateId = o.optStringOrNull("templateId"),
            timestampMs = if (o.has("timestampMs")) o.optLong("timestampMs").takeIf { it >= 0 } else null,
            updatedAt = o.optLong("updatedAt", 0L),
            isPrivate = o.optBoolean("isPrivate", false),
        )
    } catch (e: IllegalArgumentException) {
        null
    }

    private fun JSONObject.optStringOrNull(key: String): String? =
        if (has(key) && !isNull(key)) optString(key).takeIf { it.isNotBlank() } else null
}
