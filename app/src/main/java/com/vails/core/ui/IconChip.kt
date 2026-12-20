package com.vails.core.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.widget.TextView
import androidx.annotation.DrawableRes

/**
 * Chip berisi ikon vektor di tengah. Turunan TextView supaya tema (background chip, warna teks per-state
 * selected) tetap berlaku: warna ikon = warna teks chip saat ini.
 */
class IconChip(context: Context) : TextView(context) {
    private var icon: Drawable? = null
    private val iconPx = Ui.dp(context, 20)

    fun setIconRes(@DrawableRes res: Int, description: String? = null) {
        icon = context.getDrawable(res)?.mutate()
        if (description != null) contentDescription = description
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val d = icon ?: return
        d.setTint(currentTextColor)
        val l = (width - iconPx) / 2
        val t = (height - iconPx) / 2
        d.setBounds(l, t, l + iconPx, t + iconPx)
        d.draw(canvas)
    }

    override fun drawableStateChanged() { super.drawableStateChanged(); invalidate() }
}
