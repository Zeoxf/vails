package com.vails.core.viewer

import android.app.Activity
import android.content.Context
import android.media.AudioManager
import com.vails.core.ui.Ui
import com.vails.core.ui.VailsSheet
import kotlin.math.abs
import kotlin.math.roundToInt

/** Geser horizontal = seek, vertikal kiri = kecerahan, vertikal kanan = volume. */
class SwipeGestures(
    private val activity: Activity,
    private val player: PlayerController,
    private val indicator: (String) -> Unit,
) {
    private enum class Mode { NONE, SEEK, BRIGHTNESS, VOLUME }

    private var mode = Mode.NONE
    private var base = 0f
    private var target = 0
    private val audio get() = activity.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    fun move(startX: Float, startY: Float, dx: Float, dy: Float, width: Int, height: Int) {
        if (mode == Mode.NONE) {
            // Tepi layar dibiarkan untuk navigasi sistem.
            val edge = Ui.dp(activity, 32)
            if (startX < edge || startX > width - edge || startY < edge * 2 || startY > height - edge * 2) return
            if (maxOf(abs(dx), abs(dy)) < Ui.dp(activity, 16)) return
            mode = when {
                abs(dx) > abs(dy) -> if (on(activity, SEEK)) Mode.SEEK else return
                startX < width / 2 -> if (on(activity, BRIGHTNESS)) Mode.BRIGHTNESS else return
                else -> if (on(activity, VOLUME)) Mode.VOLUME else return
            }
            base = when (mode) {
                Mode.SEEK -> player.positionMs.toFloat()
                Mode.BRIGHTNESS -> activity.window.attributes.screenBrightness.takeIf { it >= 0f } ?: 0.5f
                else -> audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
            }
        }
        val factor = sensitivity(activity) / 100f
        when (mode) {
            Mode.SEEK -> {
                target = (base + dx / width * 90_000f * factor).toInt().coerceAtLeast(0)
                indicator("Ke " + TimeLabel.clock(target.toLong()))
            }
            Mode.BRIGHTNESS -> {
                val value = (base - dy / height * factor).coerceIn(0.02f, 1f)
                activity.window.attributes = activity.window.attributes.also { it.screenBrightness = value }
                indicator("Kecerahan ${(value * 100).roundToInt()}%")
            }
            Mode.VOLUME -> {
                val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val value = (base - dy / height * max * factor).roundToInt().coerceIn(0, max)
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0)
                indicator("Volume ${value * 100 / max.coerceAtLeast(1)}%")
            }
            Mode.NONE -> Unit
        }
    }

    fun end(apply: Boolean) {
        if (apply && mode == Mode.SEEK) player.seekTo(target)
        mode = Mode.NONE
    }

    companion object {
        const val SEEK = "swipe_seek"
        const val BRIGHTNESS = "swipe_brightness"
        const val VOLUME = "swipe_volume"
        const val DOUBLE_TAP = "double_tap"
        const val LONG_PRESS = "long_press"

        private fun prefs(context: Context) = context.getSharedPreferences("vails_gestures", Context.MODE_PRIVATE)
        fun on(context: Context, key: String) = prefs(context).getBoolean(key, true)
        private fun sensitivity(context: Context) = prefs(context).getInt("sensitivity", 100)

        fun showSettings(activity: Activity) {
            val sheet = VailsSheet(activity, "Geser dan tekan")
            listOf(
                SEEK to "Geser horizontal: seek", BRIGHTNESS to "Geser kiri: kecerahan", VOLUME to "Geser kanan: volume",
                DOUBLE_TAP to "Ketuk ganda", LONG_PRESS to "Tekan lama: imersif",
            ).forEach { (key, name) ->
                fun label() = "$name: " + if (on(activity, key)) "Aktif" else "Mati"
                lateinit var row: android.widget.TextView
                row = sheet.button(label(), close = false) {
                    prefs(activity).edit().putBoolean(key, !on(activity, key)).apply()
                    row.text = label()
                }
            }
            lateinit var level: android.widget.TextView
            level = sheet.button("Sensitivitas: ${sensitivity(activity)}%", close = false) {
                val next = if (sensitivity(activity) >= 150) 50 else sensitivity(activity) + 25
                prefs(activity).edit().putInt("sensitivity", next).apply()
                level.text = "Sensitivitas: $next%"
            }
            sheet.show()
        }
    }
}
