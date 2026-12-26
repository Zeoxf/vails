package com.vails.core.theme

import android.content.Context
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import com.vails.core.R

/** Font bawaan aplikasi (Plus Jakarta Sans, OFL). Font dari paket tema tetap diutamakan. */
object AppFont {
    @Volatile private var regular: Typeface? = null
    @Volatile private var bold: Typeface? = null

    fun init(context: Context) {
        if (regular != null) return
        try {
            bold = ResourcesCompat.getFont(context, R.font.jakarta_bold)
            regular = ResourcesCompat.getFont(context, R.font.jakarta_regular)
        } catch (e: Exception) {
            // tetap memakai font sistem
        }
    }

    /** Null bila family bukan sans bawaan (mis. monospace, serif) atau font belum dimuat. */
    fun forFamily(family: String, wantBold: Boolean): Typeface? {
        if (!family.startsWith("sans-serif")) return null
        return if (wantBold || family.endsWith("medium")) bold else regular
    }
}
