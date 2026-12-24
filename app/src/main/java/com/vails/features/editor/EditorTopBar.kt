package com.vails.features.editor

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import com.vails.contract.EditorTier
import java.util.Locale

/** Teks status strip; fungsi murni agar bisa diuji. */
object EditorStatus {
    fun line(message: String, durationMs: Long, keyframes: Int, freeBytes: Long) =
        String.format(Locale.US, "%s · %.1f dtk · %d keyframe · %.1f GB bebas", message, durationMs / 1000.0, keyframes, freeBytes / 1e9)
}

/** Bar atas 52dp: menu, Undo, Redo, pill Simple|Timeline|Studio, Ekspor. Warna mengikuti tema. */
class EditorTopBar(context: Context, onMenu: () -> Unit, onTier: (EditorTier) -> Unit, onExport: () -> Unit, onUndo: () -> Unit, onRedo: () -> Unit) : LinearLayout(context) {
    private val d = resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    private val narrow = resources.configuration.screenWidthDp < 380

    /** 48dp bila muat; layar sempit diperkecil agar pill mode tidak terjepit. */
    private val touch = resources.configuration.screenWidthDp.let { if (it >= 420) 48 else if (it >= 380) 44 else 40 }

    private fun round(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius * d
    }

    private fun label(value: String, size: Float) = TextView(context).apply {
        text = value
        textSize = size
        gravity = Gravity.CENTER
        maxLines = 1
        tag = "vt:font.body" // bertag agar ViewStyler tidak mengganti warna teks
    }

    private fun iconButton(res: Int, name: String, action: () -> Unit) = com.vails.core.ui.IconChip(context).apply {
        setIconRes(res, name); setOnClickListener { action() }
    }

    private val menu = iconButton(com.vails.core.R.drawable.ic_menu_lines, "Menu", onMenu)
    private val undo = iconButton(com.vails.core.R.drawable.ic_undo, "Undo", onUndo)
    private val redo = iconButton(com.vails.core.R.drawable.ic_redo, "Redo", onRedo)
    private val pill = LinearLayout(context).apply { setPadding(dp(2), dp(2), dp(2), dp(2)) }
    private val segments: Map<EditorTier, TextView> = EditorTier.values().associateWith { tier ->
        label(tier.label, if (narrow) 10f else 12f).also {
            it.setOnClickListener { onTier(tier) }
            pill.addView(it, LayoutParams(0, -1, 1f))
        }
    }
    val export: TextView = label(if (narrow) "" else "Ekspor", 13f).apply {
        tag = "vt:btn.primary"
        contentDescription = "Ekspor"
        if (narrow) {
            setCompoundDrawablesWithIntrinsicBounds(com.vails.core.R.drawable.ic_download, 0, 0, 0)
            setPadding(dp(10), 0, dp(10), 0)
        } else setPadding(dp(12), 0, dp(12), 0)
        setOnClickListener { onExport() }
    }

    init {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(4), dp(4), dp(8), dp(4))
        listOf(menu, undo, redo).forEach { addView(it, LayoutParams(dp(touch), -1)) }
        addView(pill, LayoutParams(0, dp(40), 1f).apply { marginStart = dp(4) })
        addView(export, LayoutParams(-2, dp(40)).apply { marginStart = dp(8) })
    }

    fun mode(canUndo: Boolean, canRedo: Boolean) {
        undo.isEnabled = canUndo; undo.alpha = if (canUndo) 1f else .4f
        redo.isEnabled = canRedo; redo.alpha = if (canRedo) 1f else .4f
        paint()
    }

    fun select(current: EditorTier, open: Set<EditorTier>) {
        segments.forEach { (tier, view) ->
            view.isSelected = tier == current
            view.alpha = if (tier in open) 1f else .45f
            view.contentDescription = if (tier in open) tier.label else "${tier.label}, terkunci"
        }
        paint()
    }

    private fun paint() {
        val c = com.vails.core.theme.ThemeManager.current.colors
        background = round(c.surface, 18).apply { setStroke(dp(1), c.outline) }
        pill.background = round(c.background, 20)
        listOf(menu, undo, redo).forEach { it.setTextColor(c.onBackground) }
        segments.values.forEach {
            it.setTextColor(if (it.isSelected) c.primary else c.onBackground)
            it.background = if (it.isSelected) round(c.surfaceHigh, 18) else null
        }
        export.compoundDrawableTintList = android.content.res.ColorStateList.valueOf(c.onPrimary)
    }
}
