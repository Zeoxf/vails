package com.vails.core.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import com.vails.core.theme.ThemeManager

/** Header setengah lingkaran berawan. Warna dari gradien domeRing tema aktif; logo dan tombol ditumpuk oleh layout. */
class CloudHeaderView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    var label: String = ""
        set(v) { if (field != v) { field = v; contentDescription = v; invalidate() } }

    private val d = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2 * d }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 13 * d; textAlign = Paint.Align.RIGHT; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val arch = RectF()
    private var colors = IntArray(0)

    /** Dipanggil saat ukuran atau tema berubah; shader tidak dibuat ulang di onDraw. */
    fun refresh() {
        if (width == 0) return
        val list = ThemeManager.current.spec.gradients.domeRing.colors
        colors = if (list.size > 1) list.toIntArray() else intArrayOf(list[0], list[0])
        val r = minOf(width * 0.42f, height - 4 * d)
        val cx = width / 2f
        arch.set(cx - r, height - r - 2 * d, cx + r, height + r - 2 * d)
        line.shader = LinearGradient(arch.left, 0f, arch.right, 0f, colors, null, Shader.TileMode.CLAMP)
        fill.shader = LinearGradient(arch.left, 0f, arch.right, 0f, colors, null, Shader.TileMode.CLAMP)
        fill.alpha = 38
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = refresh()

    private fun cloud(c: Canvas, x: Float, y: Float, color: Int) {
        dot.color = color
        dot.alpha = 42
        for ((dx, dy, r) in PUFFS) c.drawCircle(x + dx * d, y + dy * d, r * d, dot)
    }

    override fun onDraw(c: Canvas) {
        if (colors.isEmpty()) return
        c.drawArc(arch, 180f, 180f, true, fill)
        c.drawArc(arch, 180f, 180f, false, line)
        cloud(c, arch.left + 8 * d, height - 14 * d, colors.first())
        cloud(c, arch.right - 8 * d, height - 14 * d, colors.last())
        dot.color = colors[colors.size / 2]
        dot.alpha = 150
        for ((fx, fy) in STARS) c.drawCircle(arch.left + fx * arch.width(), fy * height, 1.4f * d, dot)
        text.color = ThemeManager.current.colors.onBackground
        c.drawText(label, arch.right - 34 * d, height - 12 * d, text)
    }

    private companion object {
        val PUFFS = listOf(Triple(-22f, 4f, 14f), Triple(-4f, -4f, 20f), Triple(18f, 3f, 15f))
        val STARS = listOf(0.18f to 0.52f, 0.29f to 0.24f, 0.71f to 0.2f, 0.83f to 0.55f, 0.62f to 0.09f)
    }
}
