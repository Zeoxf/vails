package com.vails.features.editor

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.vails.contract.TimeFormat

/** Yang boleh dilakukan panel tier terhadap host; panel tidak menyimpan state edit sendiri. */
interface EditorHost {
    val context: Context
    val session: EditorSession
    var simpleTab: Int
    var slot: Int
    var selectedKey: Long?
    fun edit(next: EditState)
    fun preview(draft: EditState)
    fun rebuild()
    fun scrub(ms: Long)
    fun play()
    fun pause()
    fun pick(request: Int)
    fun saveProject()
    fun loadProject()
    fun say(text: String)
}

object Pick { const val MEDIA = 7301; const val LUT = 7302; const val OVERLAY = 7303; const val TRACK2 = 7304 }

class Chip(val label: String, val selected: Boolean = false, val action: () -> Unit)

/** Komponen bersama ketiga tier. Tag vt:* diberi warna tema oleh core lewat ViewStyler. */
class EditorUi(val context: Context, private val panel: LinearLayout) {
    fun dp(v: Int) = (v * context.resources.displayMetrics.density).toInt()

    fun text(value: String, muted: Boolean = true) = TextView(context).apply {
        text = value
        textSize = 13f
        tag = if (muted) "vt:text.muted" else "vt:text"
        setPadding(dp(4), dp(8), dp(4), dp(2))
    }.also { panel.addView(it) }

    fun chip(c: Chip) = TextView(context).apply {
        text = c.label
        tag = "vt:chip"
        isSelected = c.selected
        gravity = Gravity.CENTER
        minHeight = dp(44)
        minWidth = dp(56)
        setPadding(dp(14), dp(6), dp(14), dp(6))
        setOnClickListener { c.action() }
    }

    fun chips(items: List<Chip>, into: LinearLayout = panel) {
        val line = LinearLayout(context)
        items.forEach { c ->
            line.addView(chip(c), LinearLayout.LayoutParams(-2, -2).apply { setMargins(0, dp(3), dp(6), dp(3)) })
        }
        into.addView(HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(line)
        })
    }

    fun chips(vararg items: Chip) = chips(items.toList())

    fun view(v: View, heightDp: Int) = panel.addView(v, LinearLayout.LayoutParams(-1, dp(heightDp)))

    /** [preview] saat digeser, [commit] saat dilepas: satu gerakan = satu langkah undo. */
    fun slider(label: String, min: Float, max: Float, value: Float, format: (Float) -> String,
               preview: (Float) -> Unit = {}, commit: (Float) -> Unit) {
        val caption = text("$label ${format(value)}")
        val steps = 1000
        fun at(p: Int) = min + (max - min) * p / steps
        panel.addView(SeekBar(context).apply {
            this.max = steps
            progress = ((value - min) / (max - min) * steps).toInt().coerceIn(0, steps)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(b: SeekBar, p: Int, user: Boolean) {
                    if (!user) return
                    caption.text = "$label ${format(at(p))}"
                    preview(at(p))
                }
                override fun onStartTrackingTouch(b: SeekBar) {}
                override fun onStopTrackingTouch(b: SeekBar) = commit(at(b.progress))
            })
        }, LinearLayout.LayoutParams(-1, dp(36)))
    }

    /** Trim & pemutaran rentang; dipakai Simple dan Timeline. */
    fun trim(host: EditorHost) {
        val session = host.session
        if (!session.isTimed) return
        val length = session.durationMs.toFloat()
        val clock = { v: Float -> TimeFormat.clock(v.toLong()) }
        slider("Awal", 0f, length, session.engine.state.inMs.toFloat(), clock) { host.edit(session.engine.state.copy(inMs = it.toLong())) }
        slider("Akhir", 0f, length, session.endMs.toFloat(), clock) { host.edit(session.engine.state.copy(outMs = it.toLong())) }
        chips(Chip("Putar rentang") { host.play() }, Chip("Jeda") { host.pause() })
    }
}
