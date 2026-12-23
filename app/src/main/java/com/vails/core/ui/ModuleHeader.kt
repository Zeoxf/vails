package com.vails.core.ui

import android.content.Context
import android.content.res.ColorStateList
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.vails.core.theme.ThemeManager
import java.util.Locale

/** Header modul ringkas: ikon, judul, deskripsi, lalu baris status. Warna dari tema aktif. */
class ModuleHeader(context: Context, icon: Int, title: String?, description: String) : LinearLayout(context) {
    private fun text(value: String, size: Float, color: Int) =
        TextView(context).apply { text = value; textSize = size; setTextColor(color) }

    val status: TextView

    init {
        val t = ThemeManager.current
        val c = t.colors
        orientation = VERTICAL
        background = t.card(16f)
        val pad = Ui.dp(context, 14)
        setPadding(pad, pad, pad, pad)
        val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(ImageView(context).apply {
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(c.primary)
        }, LayoutParams(Ui.dp(context, 36), Ui.dp(context, 36)).apply { marginEnd = Ui.dp(context, 12) })
        val words = LinearLayout(context).apply { orientation = VERTICAL }
        if (title != null) words.addView(text(title, 18f, c.onBackground))
        words.addView(text(description, 13f, c.muted))
        top.addView(words, LayoutParams(0, -2, 1f))
        addView(top)
        status = text("", 13f, c.muted).apply { setPadding(0, Ui.dp(context, 10), 0, 0) }
        addView(status)
    }

    companion object {
        fun storage(bytes: Long) = String.format(Locale.US, "%.1f GB tersedia", bytes.coerceAtLeast(0) / 1e9)
    }
}
