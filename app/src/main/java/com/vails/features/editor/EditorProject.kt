package com.vails.features.editor

import com.vails.contract.EditorTier
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Proyek tersimpan. Kunci JSON sama dengan 1.4.8 sehingga proyek lama tetap terbaca. */
data class EditorProject(val uri: String, val tier: EditorTier, val state: EditState) {

    fun encode(): String = state.let { s ->
        JSONObject().put("uri", uri).put("tier", tier.name)
            .put("exposure", s.exposure.toDouble()).put("contrast", s.contrast.toDouble()).put("saturation", s.saturation.toDouble())
            .put("filter", s.filter).put("vignette", s.vignette).put("crop", s.crop).put("grade", s.grade).put("lut", s.lut)
            .put("in", s.inMs).put("out", s.outMs).put("rotation", s.rotation)
            .put("overlay", s.overlay).put("blend", s.blend).put("opacity", s.opacity.toDouble()).put("mask", s.mask)
            .put("track2", s.track2).put("t2vol", s.track2Volume.toDouble()).put("t2off", s.track2OffsetMs)
            .put("keys", JSONArray(s.exposureKeys.map { JSONArray().put(it.timeMs).put(it.value.toDouble()).put(it.ease) }))
            .toString()
    }

    /** Tulis lewat .tmp lalu rename; proyek lama utuh bila gagal. */
    fun save(file: File) {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(encode())
        check(tmp.renameTo(file)) { "rename gagal" }
    }

    companion object {
        /** @throws org.json.JSONException bila berkas rusak. */
        fun decode(text: String): EditorProject {
            val j = JSONObject(text)
            val k = j.getJSONArray("keys")
            val state = EditState(
                j.getDouble("exposure").toFloat(), j.getDouble("contrast").toFloat(), j.getDouble("saturation").toFloat(),
                j.getString("filter"), j.getBoolean("vignette"),
                j.optString("crop", "none").let { if (it == "true") "1:1" else it }, j.getString("grade"),
                List(k.length()) { i -> k.getJSONArray(i).let { Keyframe(it.getLong(0), it.getDouble(1).toFloat(), it.getBoolean(2)) } },
                j.optString("lut"), j.optLong("in"), j.optLong("out"),
                j.optString("overlay"), j.optString("blend", "normal"), j.optDouble("opacity", .5).toFloat(),
                j.optInt("rotation"), j.optString("mask", "none"),
                j.optString("track2"), j.optDouble("t2vol", .5).toFloat(), j.optLong("t2off"),
            )
            val tier = EditorTier.values().firstOrNull { it.name == j.optString("tier") } ?: EditorTier.SIMPLE
            return EditorProject(j.optString("uri"), tier, state)
        }
    }
}
