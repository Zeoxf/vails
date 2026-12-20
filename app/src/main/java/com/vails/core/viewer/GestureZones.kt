package com.vails.core.viewer

import android.content.Context

/** Tiga zona layar untuk gestur satu tangan. */
enum class Zone {
    LEFT, CENTER, RIGHT;

    companion object {
        /** Bagi lebar menjadi tiga bagian sama besar. Lebar tak valid -> CENTER. */
        fun of(x: Float, width: Int): Zone {
            if (width <= 0) return CENTER
            val f = x / width
            return when {
                f < 1f / 3f -> LEFT
                f > 2f / 3f -> RIGHT
                else -> CENTER
            }
        }
    }
}

/** Aksi yang bisa dipasang ke zona (dipicu ketuk dua kali). */
enum class ZoneAction(val label: String) {
    NONE("Tidak ada"),
    SEEK_BACK("Mundur"),
    SEEK_FORWARD("Maju"),
    PLAY_PAUSE("Putar/Jeda (foto: zoom)"),
    ZOOM_RESET("Reset zoom"),
    OPEN_NOTES("Buka catatan"),
    NEXT_ASSET("Aset berikutnya");

    companion object {
        fun fromName(n: String?): ZoneAction? = values().firstOrNull { it.name == n }
    }
}

/** Pengaturan zona gestur, disimpan di SharedPreferences "vails". */
object GestureZonePrefs {
    private const val FILE = "vails"
    private const val KEY_STEP = "viewer_seek_step_ms"
    private const val KEY_REDACT = "viewer_redact"

    const val DEFAULT_STEP_MS = 10_000L
    val STEP_CHOICES = longArrayOf(5_000L, 10_000L, 15_000L, 30_000L)

    private fun sp(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun default(zone: Zone): ZoneAction = when (zone) {
        Zone.LEFT -> ZoneAction.SEEK_BACK
        Zone.CENTER -> ZoneAction.PLAY_PAUSE
        Zone.RIGHT -> ZoneAction.SEEK_FORWARD
    }

    fun get(c: Context, zone: Zone): ZoneAction =
        ZoneAction.fromName(sp(c).getString("viewer_zone_${zone.name}", null)) ?: default(zone)

    fun set(c: Context, zone: Zone, action: ZoneAction) {
        sp(c).edit().putString("viewer_zone_${zone.name}", action.name).apply()
    }

    fun seekStepMs(c: Context): Long = sp(c).getLong(KEY_STEP, DEFAULT_STEP_MS).coerceIn(1_000L, 120_000L)

    fun setSeekStepMs(c: Context, ms: Long) {
        sp(c).edit().putLong(KEY_STEP, ms).apply()
    }

    /** Redaksi aktif secara default (aman dulu). */
    fun redact(c: Context): Boolean = sp(c).getBoolean(KEY_REDACT, true)

    fun setRedact(c: Context, on: Boolean) {
        sp(c).edit().putBoolean(KEY_REDACT, on).apply()
    }
}
