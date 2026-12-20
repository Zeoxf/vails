package com.vails.core.theme

import android.content.Context

/** Override aksen per modul (tint indikator saja, bukan seluruh tema). Tersimpan di SharedPreferences "vails". */
object ModuleAccentPrefs {
    private const val FILE = "vails"
    private const val PREFIX = "accent_"

    fun get(context: Context, moduleId: String): Int? {
        val sp = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        return if (sp.contains(PREFIX + moduleId)) sp.getInt(PREFIX + moduleId, 0) else null
    }

    /** [color] null = hapus override. */
    fun set(context: Context, moduleId: String, color: Int?) {
        val e = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
        if (color == null) e.remove(PREFIX + moduleId) else e.putInt(PREFIX + moduleId, color or 0xFF000000.toInt())
        e.apply()
    }

    /** "#RRGGBB" atau "RRGGBB" -> ARGB opak; null bila tidak valid. */
    fun parse(hex: String): Int? {
        val h = hex.trim().removePrefix("#")
        if (h.length != 6 || !h.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return null
        return (0xFF000000.toInt()) or h.toInt(16)
    }
}
