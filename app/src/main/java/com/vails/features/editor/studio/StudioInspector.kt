package com.vails.features.editor.studio

import android.content.Context
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.vails.core.R
import com.vails.core.theme.ThemeManager
import com.vails.core.ui.IconChip
import com.vails.contract.EditorProfile

/** Panel Studio: gagang tarik + aksi, isi section, lalu navigasi bawah yang selalu terlihat. */
class StudioInspector(
    context: Context,
    onOpen: () -> Unit,
    onReset: () -> Unit,
    private val onState: (StudioState) -> Unit,
) : LinearLayout(context) {
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    val content = LinearLayout(context).apply { orientation = VERTICAL }
    private val scroll = ScrollView(context).apply { addView(content) }
    private val nav = LinearLayout(context)
    private var state = StudioState()
    private var startY = 0f

    private fun icon(res: Int, name: String, action: () -> Unit) = IconChip(context).apply {
        setIconRes(res, name); tag = "vt:btn.ghost vt:text"; setOnClickListener { action() }
    }

    // Seret hanya pada gagang, sehingga tidak berebut gestur dengan slider.
    private val handle = TextView(context).apply {
        gravity = Gravity.CENTER
        textSize = 12f
        tag = "vt:text.muted"
        contentDescription = "Ubah tinggi panel"
        setOnClickListener { onState(state.copy(size = state.size.cycle())) }
        setOnTouchListener { v, e ->
            if (e.action == MotionEvent.ACTION_DOWN) startY = e.rawY
            if (e.action == MotionEvent.ACTION_UP) {
                val dy = e.rawY - startY
                if (kotlin.math.abs(dy) < dp(16)) v.performClick() else onState(state.copy(size = state.size.step(dy < 0)))
            }
            true
        }
    }

    init {
        orientation = VERTICAL
        tag = "vt:card"
        setPadding(dp(6), dp(2), dp(6), dp(4))
        val head = LinearLayout(context)
        head.addView(icon(R.drawable.ic_folder_open, "Buka Media", onOpen), LayoutParams(dp(48), dp(48)))
        head.addView(handle, LayoutParams(0, dp(48), 1f))
        head.addView(icon(R.drawable.ic_cancel, "Reset edit", onReset), LayoutParams(dp(48), dp(48)))
        addView(head, LayoutParams(-1, -2))
        addView(scroll, LayoutParams(-1, 0))
        addView(nav, LayoutParams(-1, dp(56)))
    }

    fun show(next: StudioState, caps: EditorProfile) {
        if (next.section != state.section) scroll.scrollTo(0, 0)
        state = next
        handle.text = next.section.label
        nav.removeAllViews()
        next.sections(caps).forEach { s ->
            nav.addView(TextView(context).apply {
                text = s.label
                textSize = 11f
                gravity = Gravity.CENTER
                maxLines = 1
                tag = "vt:chip"
                isSelected = s == next.section
                setPadding(0, dp(6), 0, dp(4))
                setCompoundDrawablesWithIntrinsicBounds(0, when (s) {
                    StudioSection.COLOR -> R.drawable.ic_palette
                    StudioSection.PRESETS -> R.drawable.ic_bookmark
                    StudioSection.LAYERS -> R.drawable.ic_layers
                    StudioSection.AUDIO -> R.drawable.ic_audio
                    StudioSection.EXPORT -> R.drawable.ic_send
                }, 0, 0)
                setOnClickListener {
                    onState(state.copy(section = s, size = if (state.size == InspectorSize.COLLAPSED) InspectorSize.INTERMEDIATE else state.size))
                }
            }, LayoutParams(0, -1, 1f))
        }
        content.visibility = if (next.size == InspectorSize.COLLAPSED) View.GONE else View.VISIBLE
    }

    /** Ikon mengikuti warna teks tema; dipanggil setelah ViewStyler. */
    fun tint() {
        val muted = ThemeManager.current.colors.muted
        handle.setTextColor(muted)
        // Garis gagang digambar, bukan karakter Unicode.
        handle.setCompoundDrawablesWithIntrinsicBounds(null, android.graphics.drawable.GradientDrawable().apply {
            setColor(muted); cornerRadius = dp(2).toFloat(); setSize(dp(36), dp(4))
        }, null, null)
        for (i in 0 until nav.childCount) (nav.getChildAt(i) as TextView).let { it.compoundDrawableTintList = it.textColors }
    }

    /** [body] ukuran area kerja; kanvas selalu disisakan minimal 160dp pada portrait. */
    fun fit(body: Int, landscape: Boolean) {
        val fixed = dp(48 + 56 + 6)
        val height = if (landscape) (if (state.size == InspectorSize.COLLAPSED) 0 else body - fixed)
            else minOf((body * state.size.fraction).toInt(), body - fixed - dp(36 + 160))
        val p = scroll.layoutParams
        if (p.height != height.coerceAtLeast(0)) { p.height = height.coerceAtLeast(0); scroll.layoutParams = p }
    }
}
