package com.vails.features.editor.home

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Project(
    val id: Long, var name: String, val category: String, var uri: String = "",
    var thumb: String = "", var size: Long = 0, var durationMs: Long = 0,
    val res: String = "1080×1920", var folder: String = "", var pinned: Boolean = false, val fps: Int = 30, val background: String = "Hitam",
)

class Store(context: Context) {
    private val prefs = context.getSharedPreferences("editor_projects", Context.MODE_PRIVATE)
    val items: MutableList<Project> = runCatching {
        val a = JSONArray(prefs.getString("items", "[]"))
        MutableList(a.length()) { i ->
            val o = a.getJSONObject(i)
            Project(o.getLong("id"), o.getString("name"), o.getString("category"), o.getString("uri"),
                o.getString("thumb"), o.getLong("size"), o.getLong("duration"), o.getString("res"),
                o.getString("folder"), o.getBoolean("pinned"), o.optInt("fps", 30), o.optString("bg", "Hitam"))
        }
    }.getOrDefault(mutableListOf())

    fun save() {
        val a = JSONArray()
        items.forEach {
            a.put(JSONObject().put("id", it.id).put("name", it.name).put("category", it.category)
                .put("uri", it.uri).put("thumb", it.thumb).put("size", it.size)
                .put("duration", it.durationMs).put("res", it.res).put("folder", it.folder)
                .put("pinned", it.pinned).put("fps", it.fps).put("bg", it.background))
        }
        prefs.edit().putString("items", a.toString()).apply()
    }
}
