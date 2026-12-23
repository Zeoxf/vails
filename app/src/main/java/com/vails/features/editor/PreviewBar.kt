package com.vails.features.editor

import android.content.Context
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import java.util.Locale

object PreviewClock {
    fun format(ms: Long): String {
        val s = ms.coerceAtLeast(0) / 1000
        return String.format(Locale.US, "%02d:%02d", s / 60, s % 60)
    }

    /** "posisi / durasi"; foto (durasi 0) selalu 00:00 / 00:00. */
    fun label(timeMs: Long, lengthMs: Long) =
        format(if (lengthMs > 0) timeMs else 0) + " / " + format(lengthMs)
}

/** Bar tipis di bawah kanvas: play/pause, posisi, scrub, durasi. Nonaktif untuk foto. */
class PreviewBar(context: Context, onToggle: () -> Unit, scrub: (Long) -> Unit, released: () -> Unit) : LinearLayout(context) {
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun label() = TextView(context).apply {
        textSize = 11f
        gravity = Gravity.CENTER
        tag = "vt:text.muted vt:font.mono"
    }

    private val toggle = label().apply {
        textSize = 16f
        setOnClickListener { onToggle() }
    }
    private val clock = label()
    private val seek = SeekBar(context).apply {
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(b: SeekBar, p: Int, user: Boolean) {
                if (user) scrub(p.toLong())
            }
            override fun onStartTrackingTouch(b: SeekBar) {}
            override fun onStopTrackingTouch(b: SeekBar) = released()
        })
    }

    init {
        gravity = Gravity.CENTER_VERTICAL
        addView(toggle, LayoutParams(dp(44), -1))
        addView(clock, LayoutParams(-2, -2))
        addView(seek, LayoutParams(0, -1, 1f))
    }

    /** Studio memakai ikon vektor; Simple dan Timeline tampil seperti semula. */
    var vector = false

    fun show(timeMs: Long, lengthMs: Long, playing: Boolean) {
        val timed = lengthMs > 0
        toggle.isEnabled = timed
        seek.isEnabled = timed
        alpha = if (timed) 1f else .45f
        toggle.text = if (vector) "" else if (playing) "❚❚" else "▶"
        val icon = if (!vector) 0 else if (playing) com.vails.core.R.drawable.ic_pause else com.vails.core.R.drawable.ic_play
        toggle.setPadding(if (vector) dp(10) else 0, 0, 0, 0)
        toggle.setCompoundDrawablesWithIntrinsicBounds(icon, 0, 0, 0)
        toggle.compoundDrawableTintList = toggle.textColors
        toggle.contentDescription = if (playing) "Jeda" else "Putar"
        seek.max = lengthMs.toInt()
        seek.progress = timeMs.coerceIn(0, lengthMs).toInt()
        clock.text = PreviewClock.label(timeMs, lengthMs)
    }
}
