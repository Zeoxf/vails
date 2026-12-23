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
    private var startHeight = 0
    private var dragging = false
    private var body = 0
    private var scrollLimit = 0
    private var landscape = false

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
            val dy = e.rawY - startY
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    startY = e.rawY
                    startHeight = if (content.visibility == View.VISIBLE) scroll.height else 0
                    v.parent.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_MOVE -> if (!landscape && (dragging || kotlin.math.abs(dy) >= dp(8))) {
                    dragging = true
                    content.visibility = View.VISIBLE
                    setScrollHeight((startHeight - dy.toInt()).coerceIn(0, scrollLimit))
                }
                MotionEvent.ACTION_UP -> {
                    val moved = dragging
                    dragging = false
                    when {
                        moved && body > 0 -> onState(state.copy(size = InspectorSize.nearest((startHeight - dy) / body)))
                        kotlin.math.abs(dy) < dp(16) -> v.performClick()
                        else -> onState(state.copy(size = state.size.step(dy < 0)))
                    }
                }
                MotionEvent.ACTION_CANCEL -> { dragging = false; onState(state) }
            }
            true
        }
    }

    private fun setScrollHeight(value: Int) {
        val p = scroll.layoutParams
        if (p.height != value) { p.height = value; scroll.layoutParams = p }
    }

    init {
        orientation = VERTICAL
        tag = "vt:card"
        setPadding(dp(6), dp(2), dp(6), dp(4))
        val head = LinearLayout(context)
        head.addView(icon(R.drawable.ic_folder_open, "Buka Media", onOpen), LayoutParams(dp(48), dp(48)))
        head.addView(handle, LayoutParams(0, dp(48), 1f))
        head.addView(icon(R.drawable.ic_reset, "Reset edit", onReset), LayoutParams(dp(48), dp(48)))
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
                    StudioSection.EFFECTS -> R.drawable.ic_sparkles
                    StudioSection.LAYERS -> R.drawable.ic_layers
                    StudioSection.AUDIO -> R.drawable.ic_audio
                    StudioSection.TOOLS -> R.drawable.ic_settings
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
        this.body = body
        this.landscape = landscape
        val fixed = dp(48 + 56 + 6)
        scrollLimit = (if (landscape) body - fixed
            else minOf((body * InspectorSize.EXPANDED.fraction).toInt(), body - fixed - dp(36 + 160))).coerceAtLeast(0)
        if (dragging) return // tata letak kanvas berubah saat diseret; jangan lawan jari pengguna
        // Landscape: tinggi tetap penuh walau collapsed agar navigasi tidak naik.
        setScrollHeight(if (landscape) scrollLimit else minOf((body * state.size.fraction).toInt(), scrollLimit))
    }
}
