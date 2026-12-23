package com.vails.features.editor

import android.content.Context
import android.graphics.Color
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

/** Bar atas 52dp: menu, judul, pill Simple|Timeline|Studio, Ekspor. Warna gelap tetap di semua tema. */
class EditorTopBar(context: Context, onMenu: () -> Unit, onTier: (EditorTier) -> Unit, onExport: () -> Unit, onUndo: () -> Unit, onRedo: () -> Unit) : LinearLayout(context) {
    private val d = resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()

    private fun round(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius * d
    }

    private fun label(value: String, size: Float) = TextView(context).apply {
        text = value
        textSize = size
        gravity = Gravity.CENTER
        maxLines = 1
        setTextColor(Color.WHITE)
        tag = "vt:font.body" // bertag agar ViewStyler tidak mengganti warna teks
    }

    private val segments: Map<EditorTier, TextView>
    val export: TextView

    private fun iconButton(res: Int, name: String, action: () -> Unit) = com.vails.core.ui.IconChip(context).apply {
        setIconRes(res, name); setOnClickListener { action() }
    }
    private val menuIcon = iconButton(com.vails.core.R.drawable.ic_menu_lines, "Menu", onMenu)
    private val undo = iconButton(com.vails.core.R.drawable.ic_undo, "Undo", onUndo)
    private val redo = iconButton(com.vails.core.R.drawable.ic_redo, "Redo", onRedo)
    private lateinit var menuText: TextView
    private lateinit var title: TextView
    private lateinit var pill: LinearLayout

    /** Studio: ikon vektor, Undo/Redo, dan warna tema aktif. Tier lain tampil seperti semula. */
    fun mode(studio: Boolean, canUndo: Boolean, canRedo: Boolean) {
        listOf(menuIcon, undo, redo).forEach { it.visibility = if (studio) VISIBLE else GONE }
        menuText.visibility = if (studio) GONE else VISIBLE
        title.visibility = if (studio) GONE else VISIBLE
        undo.isEnabled = canUndo; undo.alpha = if (canUndo) 1f else .4f
        redo.isEnabled = canRedo; redo.alpha = if (canRedo) 1f else .4f
        val c = com.vails.core.theme.ThemeManager.current.colors
        val ink = if (studio) c.onBackground else Color.WHITE
        (segments.values + menuIcon + undo + redo).forEach { it.setTextColor(ink) }
        pill.background = round(if (studio) c.background else Color.argb(35, 255, 255, 255), 20)
        background = round(if (studio) c.surface else Color.argb(225, 18, 22, 34), 18)
            .apply { setStroke(dp(1), if (studio) c.outline else Color.argb(45, 255, 255, 255)) }
        segments.values.filter { it.isSelected }.forEach { it.background = round(if (studio) c.surfaceHigh else Color.argb(80, 255, 255, 255), 18) }
    }

    init {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(4), dp(4), dp(8), dp(4))
        background = round(Color.argb(225, 18, 22, 34), 18).apply { setStroke(dp(1), Color.argb(45, 255, 255, 255)) }
        addView(label("☰", 20f).also { menuText = it }.apply {
            contentDescription = "Menu"
            setOnClickListener { onMenu() }
        }, LayoutParams(dp(40), -1))
        addView(menuIcon, LayoutParams(dp(40), -1))
        addView(undo, LayoutParams(dp(40), -1))
        addView(redo, LayoutParams(dp(40), -1))
        addView(label("Editor", 15f).also { title = it }, LayoutParams(-2, -1).apply { marginEnd = dp(8) })
        pill = LinearLayout(context).apply {
            background = round(Color.argb(35, 255, 255, 255), 20)
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }
        segments = EditorTier.values().associateWith { tier ->
            label(tier.label, 11f).also {
                it.setOnClickListener { onTier(tier) }
                pill.addView(it, LayoutParams(0, -1, 1f))
            }
        }
        addView(pill, LayoutParams(0, dp(40), 1f))
        export = label("Ekspor", 13f).apply {
            tag = "vt:btn.primary"
            setPadding(dp(12), 0, dp(12), 0)
            setOnClickListener { onExport() }
        }
        addView(export, LayoutParams(-2, dp(40)).apply { marginStart = dp(8) })
    }

    fun select(current: EditorTier, open: Set<EditorTier>) = segments.forEach { (tier, view) ->
        view.isSelected = tier == current
        view.background = if (tier == current) round(Color.argb(80, 255, 255, 255), 18) else null
        view.alpha = if (tier in open) 1f else .45f
        view.contentDescription = if (tier in open) tier.label else "${tier.label}, terkunci"
    }
}
