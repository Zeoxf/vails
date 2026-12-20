package com.vails.core.viewer.glass

import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.view.Gravity
import com.vails.contract.AssetKind
import com.vails.core.theme.ThemeApplier
import com.vails.contract.ThemeColors
import com.vails.core.theme.ThemeMdParser

/**
 * Token turunan "Glass" (spesifikasi Floating Glass Stage §2.2). Semua dihitung dari token tema yang sudah ada,
 * jadi tema tidak perlu mengisi apa pun. Blur belum dipasang: di API < 31 alfa dinaikkan +0x1A sesuai spesifikasi.
 */
object GlassStyle {
    const val ALPHA_PILL = 0xCC
    const val ALPHA_DOCK = 0xD9
    const val ALPHA_SHEET = 0xF2
    private const val ALPHA_STROKE = 0x99
    private const val ALPHA_SHEEN = 0x14

    private fun boost(): Int = if (Build.VERSION.SDK_INT < 31) 0x1A else 0

    private fun argb(color: Int, alpha: Int): Int = (alpha.coerceIn(0, 0xFF) shl 24) or (color and 0x00FFFFFF)

    fun pill(t: ThemeApplier): Drawable = glass(t, ALPHA_PILL + boost(), 20f, null)
    fun dock(t: ThemeApplier): Drawable = glass(t, ALPHA_DOCK + boost(), 28f, null)
    fun card(t: ThemeApplier): Drawable = glass(t, ALPHA_SHEET + boost(), 16f, null)

    /** Lembar (sheet): hanya sudut atas membulat. */
    fun sheet(t: ThemeApplier): Drawable {
        val r = t.dp(28f)
        return glass(t, ALPHA_SHEET + boost(), 28f, floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f))
    }

    /** Cincin aksen untuk tombol Capture (diameter ditentukan view-nya). */
    fun ring(t: ThemeApplier, accent: Int): Drawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(argb(t.colors.surface, ALPHA_DOCK + boost()))
        setStroke(t.dpi(3), accent)
    }

    /** Aksen mikro per tipe media (§2.3). Override pengguna (Aksen modul) menggantikannya. */
    fun accentFor(kind: AssetKind, c: ThemeColors, userOverride: Int? = null): Int {
        if (userOverride != null) return userOverride
        return when (kind) {
            AssetKind.VIDEO -> c.primary
            AssetKind.PHOTO -> c.accent
            else -> ThemeMdParser.blend(c.primary, c.accent, 0.5f)
        }
    }

    private fun glass(t: ThemeApplier, alpha: Int, radiusDp: Float, radii: FloatArray?): Drawable {
        val c = t.colors
        val safe = GlassContrast.safeAlpha(alpha, c.onBackground, c.surface)   // kontras teks ≥ 4,5:1
        val base = GradientDrawable().apply {
            setColor(argb(c.surface, safe))
            if (radii != null) cornerRadii = radii else cornerRadius = t.dp(radiusDp)
            setStroke(t.dpi(1), argb(c.outline, ALPHA_STROKE))
        }
        val sheen = GradientDrawable().apply { setColor(argb(c.onBackground, ALPHA_SHEEN)) }
        return LayerDrawable(arrayOf<Drawable>(base, sheen)).apply {
            val inset = (t.dp(radiusDp) * 0.6f).toInt()
            setLayerGravity(1, Gravity.TOP or Gravity.FILL_HORIZONTAL)
            setLayerHeight(1, t.dpi(1))
            setLayerInsetTop(1, t.dpi(1))
            setLayerInsetLeft(1, inset)
            setLayerInsetRight(1, inset)
        }
    }
}
