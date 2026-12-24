package com.vails.features.editor

import android.content.Context
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.vails.contract.EditorTier

/** Susunan dock; murni (tanpa View) agar bisa diuji. Pindah tier hanya lewat bar atas. */
object DockSpec {
    val TOOLS = listOf("Potong", "Filter", "Atur", "Overlay", "Teks", "Musik")
    const val EXPORT = "Ekspor"

    /** Panel paling tinggi [want] dan tidak pernah lebih tinggi daripada kanvas. */
    fun panelHeight(preview: Int, panel: Int, want: Int) = minOf(want, (preview + panel) / 2).coerceAtLeast(0)
}

/** Dock bawah: kartu alat (Simple), lalu isi tier aktif di [panel]. Tidak menyimpan state edit. */
class EditorDock(
    context: Context,
    onTool: (Int) -> Unit,
    onExport: () -> Unit,
) : LinearLayout(context) {
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    val panel = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val scroll = ScrollView(context).apply { addView(panel) }
    private val tabRow = LinearLayout(context)
    /** Tidak ikut tergulir (mis. track Timeline). */
    val pinned = LinearLayout(context).apply { orientation = VERTICAL }
    private var shown = ""

    private fun button(label: String, style: String, action: () -> Unit) = TextView(context).apply {
        text = label
        textSize = 12f
        gravity = Gravity.CENTER
        maxLines = 1
        tag = style
        setOnClickListener { action() }
    }

    private fun cell() = LayoutParams(0, -1, 1f).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }

    private fun tab(label: String, icon: Int, action: () -> Unit) = button(label, "vt:key", action).also {
        it.textSize = 11f
        it.setPadding(0, dp(10), 0, dp(7))
        it.compoundDrawablePadding = dp(2)
        it.setCompoundDrawablesWithIntrinsicBounds(0, icon, 0, 0)
        tabRow.addView(it, cell())
    }

    private val tools = DockSpec.TOOLS.mapIndexed { i, name ->
        tab(name, when (i) {
            0 -> com.vails.core.R.drawable.ic_editor
            1 -> com.vails.core.R.drawable.ic_palette
            2 -> com.vails.core.R.drawable.ic_settings
            3 -> com.vails.core.R.drawable.ic_sparkles
            4 -> com.vails.core.R.drawable.ic_editor
            else -> com.vails.core.R.drawable.ic_folder_open
        }) { onTool(i) }
    }
    private val export = tab(DockSpec.EXPORT, com.vails.core.R.drawable.ic_download, onExport)
        .also { it.tag = "vt:btn.primary"; it.visibility = GONE } // Ekspor ada di bilah atas

    init {
        orientation = VERTICAL
        tag = "vt:hero"
        setPadding(dp(6), dp(6), dp(6), dp(6))
        addView(tabRow, LayoutParams(-1, dp(64)))
        addView(pinned, LayoutParams(-1, -2))
        addView(scroll, LayoutParams(-1, dp(200)))
    }

    fun update(tier: EditorTier, tool: Int) {
        tabRow.visibility = if (tier == EditorTier.SIMPLE) VISIBLE else GONE
        tools.forEachIndexed { i, view -> view.isSelected = i == tool }
        // Ikon diwarnai setelah tema diterapkan.
        (tools + export).forEach { view -> view.post { view.compoundDrawableTintList = view.textColors } }
        val key = "$tier/$tool"
        if (key != shown) {
            shown = key
            scroll.scrollTo(0, 0)
        }
    }

    /** Dipanggil setelah layout. [side] = panel di samping kanvas (landscape), mengisi sisa tinggi. */
    fun fit(previewPx: Int, workspace: Boolean, rootPx: Int, side: Boolean) {
        if (!side && previewPx + scroll.height <= 0) return
        val want = if (workspace) (rootPx * .36f).toInt() else dp(200)
        val height = if (side) 0 else DockSpec.panelHeight(previewPx, scroll.height, want)
        val weight = if (side) 1f else 0f
        val params = scroll.layoutParams as LayoutParams
        if (params.height != height || params.weight != weight) {
            params.height = height
            params.weight = weight
            scroll.layoutParams = params
        }
    }
}
