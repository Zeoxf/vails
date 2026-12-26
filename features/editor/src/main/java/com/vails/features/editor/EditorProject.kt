package com.vails.features.editor

import com.vails.contract.EditorTier
import com.vails.contract.SafeJsonFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Proyek tersimpan. Kunci JSON sama dengan 1.4.8 sehingga proyek lama tetap terbaca. */
data class EditorProject(val uri: String, val tier: EditorTier, val state: EditState, val profile: String = "standard") {

    fun encode(): String = state.let { s ->
        JSONObject().put("uri", uri).put("tier", tier.name).put("profile", profile)
            .put("exposure", s.exposure.toDouble()).put("contrast", s.contrast.toDouble()).put("saturation", s.saturation.toDouble())
            .put("filter", s.filter).put("vignette", s.vignette).put("crop", s.crop).put("grade", s.grade).put("lut", s.lut)
            .put("in", s.inMs).put("out", s.outMs).put("rotation", s.rotation)
            .put("overlay", s.overlay).put("blend", s.blend).put("opacity", s.opacity.toDouble()).put("mask", s.mask)
            .put("layers", LayerStack.encode(s.layers)).put("text", s.text).put("tcolor", s.textColor).put("tsize", s.textSize.toDouble())
            .put("tx", s.textX.toDouble()).put("ty", s.textY.toDouble())
            .put("track2", s.track2).put("t2vol", s.track2Volume.toDouble()).put("t2off", s.track2OffsetMs)
            .put("keys", keysJson(s.exposureKeys)).put("ckeys", keysJson(s.contrastKeys)).put("skeys", keysJson(s.saturationKeys))
            .put("clips", JSONArray(s.clips.map { JSONArray().put(it.uri).put(it.durationMs).put(it.inMs).put(it.outMs) }))
            .put("fx", JSONArray(s.fx.map { JSONArray().put(it.type).put(it.amount.toDouble()).put(it.on).put(keysJson(it.keys)).also { row ->
                if (it.params.isNotEmpty()) row.put(JSONObject().also { o ->
                    it.params.forEach { (id, p) -> o.put(id, JSONObject().put("v", p.value.toDouble()).put("k", keysJson(p.keys))) }
                })
            } }))
            .toString()
    }

    /** Tulis atomik; proyek lama yang rusak dikarantina dulu, tidak ditimpa begitu saja. */
    fun save(file: File) {
        if (file.exists() && runCatching { decode(file.readText()) }.isFailure) {
            check(SafeJsonFile.quarantine(file) != null) { "karantina proyek lama gagal" }
        }
        SafeJsonFile.writeAtomic(file, encode())
    }

    private fun keysJson(keys: List<Keyframe>) = JSONArray(keys.map { JSONArray().put(it.timeMs).put(it.value.toDouble()).put(it.ease) })

    companion object {
        /** @throws org.json.JSONException bila berkas rusak. */
        fun decode(text: String): EditorProject {
            val j = JSONObject(text)
            fun keys(a: JSONArray?) = List(a?.length() ?: 0) { i ->
                a!!.getJSONArray(i).let { Keyframe(it.getLong(0), it.getDouble(1).toFloat(), it.getBoolean(2)) }
            }
            val clips = j.optJSONArray("clips")
            val state = EditState(
                j.getDouble("exposure").toFloat(), j.getDouble("contrast").toFloat(), j.getDouble("saturation").toFloat(),
                j.getString("filter"), j.getBoolean("vignette"),
                j.optString("crop", "none").let { if (it == "true") "1:1" else it }, j.getString("grade"),
                keys(j.getJSONArray("keys")),
                j.optString("lut"), j.optLong("in"), j.optLong("out"),
                j.optString("overlay"), j.optString("blend", "normal"), j.optDouble("opacity", .5).toFloat(),
                j.optInt("rotation"), j.optString("mask", "none"),
                j.optString("track2"), j.optDouble("t2vol", .5).toFloat(), j.optLong("t2off"),
                keys(j.optJSONArray("ckeys")), keys(j.optJSONArray("skeys")),
                List(clips?.length() ?: 0) { i -> clips!!.getJSONArray(i).let { Clip(it.getString(0), it.getLong(1), it.getLong(2), it.getLong(3)) } },
                j.optJSONArray("fx").let { a ->
                    List(a?.length() ?: 0) { i ->
                        a!!.getJSONArray(i).let { row ->
                            val type = row.getString(0)
                            val extra = row.optJSONObject(4)
                            // Id yang belum dikenal (mis. dari versi lebih baru) dipertahankan, tidak dirender.
                            val known = FxParams.extras(type).associateBy { it.id }
                            val params = extra?.keys()?.asSequence()?.mapNotNull { id ->
                                val o = extra.optJSONObject(id) ?: return@mapNotNull null
                                val raw = o.optDouble("v").toFloat()
                                val v = known[id]?.clean(raw) ?: raw.takeIf { it.isFinite() } ?: return@mapNotNull null
                                id to ParamValue(v, keys(o.optJSONArray("k")))
                            }?.toMap().orEmpty()
                            Fx(type, row.getDouble(1).toFloat(), row.getBoolean(2), keys(row.getJSONArray(3)), params)
                        }
                    }.filter { it.type in FxStack.TYPES }
                },
                layers = LayerStack.decode(j.optJSONArray("layers")), text = j.optString("text"), textColor = j.optInt("tcolor", -1),
                textSize = j.optDouble("tsize", .08).toFloat(),
                textX = j.optDouble("tx", .5).toFloat(), textY = j.optDouble("ty", .8).toFloat(),
            )
            val tier = EditorTier.values().firstOrNull { it.name == j.optString("tier") } ?: EditorTier.SIMPLE
            return EditorProject(j.optString("uri"), tier, state, j.optString("profile", "standard"))
        }
    }
}
