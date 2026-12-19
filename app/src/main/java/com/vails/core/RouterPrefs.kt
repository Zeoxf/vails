package com.vails.core

import android.content.Context
import com.vails.contract.ModuleRouter

/** Preferensi mode router (monolith/split), dipakai bersama oleh semua layar core. */
object RouterPrefs {
    private const val FILE = "vails"
    private const val KEY_MODE = "router_mode"

    fun load(context: Context): ModuleRouter.Mode =
        runCatching {
            ModuleRouter.Mode.valueOf(
                context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY_MODE, null).orEmpty()
            )
        }.getOrDefault(ModuleRouter.Mode.MONOLITH)

    fun save(context: Context, mode: ModuleRouter.Mode) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY_MODE, mode.name).apply()
    }
}
