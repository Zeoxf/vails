package com.vails.core.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.ImageSpan
import android.widget.TextView
import androidx.annotation.DrawableRes
import com.vails.core.R
import com.vails.core.theme.ThemeManager

/**
 * Ikon vektor selaras tema (pengganti emoji/simbol Unicode). Semua ikon bergaya sama dengan ikon drawer
 * (Material terisi, putih → diwarnai lewat tint dari warna tema).
 */
object Icons {

    /** Span ikon rata-tengah terhadap teks (tidak menambah tinggi baris). */
    class CenterImageSpan(d: Drawable) : ImageSpan(d) {
        override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int =
            drawable.bounds.right + drawable.bounds.left

        override fun draw(
            canvas: Canvas, text: CharSequence?, start: Int, end: Int,
            x: Float, top: Int, y: Int, bottom: Int, paint: Paint,
        ) {
            val fm = paint.fontMetricsInt
            val centerY = (y + fm.descent + y + fm.ascent) / 2
            canvas.save()
            canvas.translate(x, (centerY - drawable.bounds.height() / 2).toFloat())
            drawable.draw(canvas)
            canvas.restore()
        }
    }

    fun drawable(ctx: Context, @DrawableRes res: Int, color: Int, sizePx: Int): Drawable {
        val d = ctx.getDrawable(res)!!.mutate()
        d.setTint(color)
        d.setBounds(0, 0, sizePx, sizePx)
        return d
    }

    private fun sizeFor(tv: TextView) = (tv.textSize * 1.1f).toInt()

    /** Penanda teks sistem (status/hasil) → ikon vektor. Dipakai [IconTextView]; BUKAN untuk teks isian pengguna. */
    private val markers: Map<Char, Int> = mapOf(
        '✓' to R.drawable.ic_check_circle,
        '✗' to R.drawable.ic_cancel,
        '⚠' to R.drawable.ic_warning,
        '●' to R.drawable.ic_status_dot,
        '○' to R.drawable.ic_circle_outline,
        '⏸' to R.drawable.ic_pause,
    )

    fun inline(tv: TextView, text: CharSequence, color: Int): CharSequence {
        if (text.none { it in markers }) return text
        val c = ThemeManager.current.colors
        val size = sizeFor(tv).coerceAtLeast(Ui.dp(tv.context, 12))
        val sb = SpannableStringBuilder(text)
        for (i in text.indices) {
            val res = markers[text[i]] ?: continue
            val tint = when (text[i]) {
                '✓' -> c.ok
                '✗' -> c.bad
                '⚠' -> c.warn
                else -> color
            }
            sb.setSpan(CenterImageSpan(drawable(tv.context, res, tint, size)), i, i + 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return sb
    }

    /** Teks dengan ikon di depan (aman untuk teks pengguna: hanya awalan yang diganti). */
    fun withPrefix(tv: TextView, @DrawableRes res: Int, text: CharSequence, color: Int = tv.currentTextColor): CharSequence {
        val sb = SpannableStringBuilder("\uFFFC\u00A0").append(text)
        sb.setSpan(CenterImageSpan(drawable(tv.context, res, color, sizeFor(tv))), 0, 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        return sb
    }
}
