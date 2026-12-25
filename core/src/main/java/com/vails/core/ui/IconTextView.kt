package com.vails.core.ui

import android.content.Context
import android.content.res.ColorStateList
import android.util.AttributeSet
import android.widget.TextView

/**
 * TextView untuk teks SISTEM (status, hasil tes, peringatan): penanda ● ○ ✓ ✗ ⚠ otomatis menjadi ikon vektor
 * yang mengikuti warna tema/teks. Jangan dipakai untuk isian bebas pengguna.
 */
class IconTextView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyle: Int = android.R.attr.textViewStyle,
) : TextView(context, attrs, defStyle) {

    private var raw: CharSequence? = null
    private var converting = false

    override fun setText(text: CharSequence?, type: TextView.BufferType?) {
        if (converting || text == null) { super.setText(text, type); return }
        raw = text
        converting = true
        try {
            super.setText(Icons.inline(this, text, currentTextColor), TextView.BufferType.SPANNABLE)
        } finally { converting = false }
    }

    private fun refresh() { raw?.let { setText(it) } }

    override fun setTextColor(color: Int) { super.setTextColor(color); refresh() }
    override fun setTextColor(colors: ColorStateList?) { super.setTextColor(colors); refresh() }
}
