package com.vails.features.editor

import android.content.Context
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.vails.contract.EditorTier

/** Susunan dock; murni (tanpa View) agar bisa diuji. */
object DockSpec {
    val TOOLS = listOf("Filter", "Adjust", "Efek", "Trim")

    /** Tab alat Simple punya [tool]; akses cepat tier lain punya [tier]. */
    data class Tab(val label: String, val tool: Int? = null, val tier: EditorTier? = null)

    /** Aditif: tab Timeline/Studio hanya muncul bila tier-nya terbuka. */
    fun tabs(open: Set<EditorTier>) = TOOLS.mapIndexed { i, name -> Tab(name, tool = i) } +
        listOf(EditorTier.TIMELINE, EditorTier.STUDIO).filter { it in open }.map { Tab(it.label, tier = it) }

    fun selected(tab: Tab, tier: EditorTier, tool: Int) =
        if (tab.tier != null) tab.tier == tier else tier == EditorTier.SIMPLE && tab.tool == tool

    /** Panel paling tinggi [want] dan tidak pernah lebih tinggi daripada kanvas. */
    fun panelHeight(preview: Int, panel: Int, want: Int) = minOf(want, (preview + panel) / 2).coerceAtLeast(0)
}

/** Dock bawah: strip aksi, tab alat, lalu isi tier aktif di [panel]. Tidak menyimpan state edit. */
class EditorDock(
    context: Context,
    onOpen: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onReset: () -> Unit,
    private val onTool: (Int) -> Unit,
    private val onTier: (EditorTier) -> Unit,
) : LinearLayout(context) {
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    val panel = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val scroll = ScrollView(context).apply { addView(panel) }
    private val tabRow = LinearLayout(context)
    private var tabs = emptyList<Pair<DockSpec.Tab, TextView>>()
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

    private val open = button("Buka Media", "vt:btn.ghost vt:text", onOpen)
    private val undo = button("Undo", "vt:btn.ghost vt:text", onUndo)
    private val redo = button("Redo", "vt:btn.ghost vt:text", onRedo)
    private val reset = button("Reset", "vt:btn.ghost vt:text", onReset)

    init {
        orientation = VERTICAL
        tag = "vt:card"
        setPadding(dp(6), dp(6), dp(6), dp(6))
        val actions = LinearLayout(context)
        listOf(open, undo, redo, reset).forEach { actions.addView(it, cell()) }
        addView(actions, LayoutParams(-1, dp(44)))
        addView(tabRow, LayoutParams(-1, dp(58)))
        addView(scroll, LayoutParams(-1, dp(176)))
    }

    private fun enable(v: TextView, on: Boolean) {
        v.isEnabled = on
        v.alpha = if (on) 1f else .4f
    }

    fun update(tier: EditorTier, openTiers: Set<EditorTier>, tool: Int, canUndo: Boolean, canRedo: Boolean, canReset: Boolean) {
        enable(undo, canUndo)
        enable(redo, canRedo)
        enable(reset, canReset)
        val wanted = DockSpec.tabs(openTiers)
        // Tab hanya dibuat ulang bila tier yang terbuka berubah.
        if (wanted != tabs.map { it.first }) {
            tabRow.removeAllViews()
            tabs = wanted.map { tab ->
                val view = button(tab.label, "vt:chip") { tab.tier?.let(onTier) ?: onTool(tab.tool ?: 0) }
                view.textSize = 11f
                view.setCompoundDrawablesWithIntrinsicBounds(0, when (tab.tool) {
                    0 -> com.vails.core.R.drawable.ic_palette
                    1 -> com.vails.core.R.drawable.ic_settings
                    2 -> com.vails.core.R.drawable.ic_sparkles
                    3 -> com.vails.core.R.drawable.ic_editor
                    else -> com.vails.core.R.drawable.ic_layers
                }, 0, 0)
                tabRow.addView(view, cell())
                tab to view
            }
        }
        tabs.forEach { (tab, view) ->
            view.isSelected = DockSpec.selected(tab, tier, tool)
            view.post { view.compoundDrawableTintList = view.textColors } // setelah tema diterapkan
        }
        val key = "$tier/$tool"
        if (key != shown) {
            shown = key
            scroll.scrollTo(0, 0)
        }
    }

    /** Dipanggil setelah layout: [previewPx] tinggi kanvas, [rootPx] tinggi layar Editor. */
    fun fit(previewPx: Int, workspace: Boolean, rootPx: Int) {
        if (previewPx + scroll.height <= 0) return
        val want = if (workspace) (rootPx * .34f).toInt() else dp(176)
        val height = DockSpec.panelHeight(previewPx, scroll.height, want)
        val params = scroll.layoutParams
        if (params.height != height) {
            params.height = height
            scroll.layoutParams = params
        }
    }
}
