package com.vails.core.viewer.chrome

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View

/**
 * Mengatur tampil/hilang/redup panel kaca (pill atas + dock bawah) sesuai aturan §3.3.
 * [policy] dibaca ulang setiap [poke], jadi aturan mengikuti state terbaru tanpa perlu dipasang ulang.
 * Animasi 180ms mengikuti ANIMATOR_DURATION_SCALE; bila 0 = langsung.
 */
class ChromeController(private val context: Context, private val views: List<View>) {

    enum class Idle { NONE, HIDE, DIM }

    private val handler = Handler(Looper.getMainLooper())
    var policy: () -> Idle = { Idle.NONE }
    var onVisibilityChanged: ((Boolean) -> Unit)? = null
    /** Jarak geser (px) tiap panel saat tersembunyi; panel tanpa entri hanya memudar. */
    var slides: Map<View, Float> = emptyMap()
    var visible = true
        private set

    private val hideRunnable = Runnable { hide() }
    private val dimRunnable = Runnable { applyAlpha(DIM_ALPHA) }

    /** Tampil penuh lalu jadwalkan hide/dim menurut [policy]. */
    fun poke() {
        handler.removeCallbacks(hideRunnable)
        handler.removeCallbacks(dimRunnable)
        setVisible(true, 1f)
        when (policy()) {
            Idle.HIDE -> handler.postDelayed(hideRunnable, HIDE_MS)
            Idle.DIM -> handler.postDelayed(dimRunnable, DIM_MS)
            Idle.NONE -> Unit
        }
    }

    fun hide() {
        handler.removeCallbacks(hideRunnable)
        handler.removeCallbacks(dimRunnable)
        setVisible(false, 0f)
    }

    fun toggle() { if (visible) hide() else poke() }

    fun release() {
        handler.removeCallbacksAndMessages(null)
        views.forEach { it.animate().cancel() }
    }

    private fun duration(): Long {
        val scale = try {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        } catch (e: Exception) { 1f }
        return if (scale <= 0f) 0L else FADE_MS
    }

    private fun applyAlpha(alpha: Float) {
        if (!visible) return
        val d = duration()
        for (v in views) {
            v.animate().cancel()
            if (d == 0L) { v.alpha = alpha; v.translationY = 0f }
            else v.animate().alpha(alpha).translationY(0f).setDuration(d).start()
        }
    }

    private fun setVisible(show: Boolean, alpha: Float) {
        val changed = visible != show
        visible = show
        val d = duration()
        for (v in views) {
            v.animate().cancel()
            if (show) {
                v.visibility = View.VISIBLE
                if (d == 0L) { v.alpha = alpha; v.translationY = 0f }
                else v.animate().alpha(alpha).translationY(0f).setDuration(d).start()
            } else if (d == 0L) {
                v.alpha = 0f
                v.visibility = View.GONE
            } else {
                v.animate().alpha(0f).translationY(slides[v] ?: 0f).setDuration(d).withEndAction { if (!visible) v.visibility = View.GONE }.start()
            }
        }
        if (changed) onVisibilityChanged?.invoke(show)
    }

    companion object {
        const val FADE_MS = 180L
        const val HIDE_MS = 3500L
        const val DIM_MS = 5000L
        const val DIM_ALPHA = 0.6f
    }
}
