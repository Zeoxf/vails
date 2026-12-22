package com.vails.core.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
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

    /** 0 = penuh, 1 = tergulir: bintang memudar lebih dulu, lalu awan bergeser keluar. */
    var collapse = 0f
        set(v) { if (field != v) { field = v; invalidate() } }

    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 17 * d; textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val arch = RectF()
    private val star = Path()
    private var colors = IntArray(0)
    private var arcShader: Shader? = null
    private var puffs = emptyList<Puff>()
    private var glare: Shader? = null
    private var fade: Shader? = null
    private var shore = 0f

    private class Puff(val x: Float, val y: Float, val r: Float, val shader: Shader)

    /** Dipanggil saat ukuran atau tema berubah; shader tidak dibuat ulang di onDraw. */
    fun refresh() {
        if (width == 0) return
        val list = ThemeManager.current.spec.gradients.domeRing.colors
        colors = if (list.size > 1) list.toIntArray() else intArrayOf(list[0], list[0])
        val r = minOf(width * 0.43f, height - 59 * d)
        val cx = width / 2f
        arch.set(cx - r, 10 * d, cx + r, 10 * d + 2 * r)
        arcShader = LinearGradient(arch.left, 0f, arch.right, 0f, colors, null, Shader.TileMode.CLAMP)
        val base = arch.centerY()
        fun side(edge: Float, dir: Float, color: Int) = CLOUD.map { (dx, dy, pr) ->
            val x = edge + dir * dx * d
            val y = base + dy * d
            val rad = pr * d
            val mid = (color and 0x00FFFFFF) or 0x66000000
            val core = (color and 0x00FFFFFF) or 0x33000000
            Puff(x, y, rad, RadialGradient(x, y - rad * 0.25f, rad * 1.25f, intArrayOf(core, mid, color and 0x00FFFFFF), floatArrayOf(0f, 0.62f, 1f), Shader.TileMode.CLAMP))
        }
        puffs = side(0f, 1f, colors.first()) + side(width.toFloat(), -1f, colors.last())
        shore = base + 14 * d
        val soft = colors.first() and 0x00FFFFFF
        glare = RadialGradient(cx, shore, r, intArrayOf(soft or 0x2E000000, soft), null, Shader.TileMode.CLAMP)
        val bg = ThemeManager.current.colors.background
        fade = LinearGradient(0f, shore, 0f, height.toFloat(), bg and 0x00FFFFFF, bg, Shader.TileMode.CLAMP)
        invalidate()
    }

    /** Pantulan pesisir: bias cahaya, riak tipis, lalu memudar ke latar. */
    private fun drawShore(c: Canvas) {
        paint.shader = glare
        c.drawRect(0f, shore, width.toFloat(), height.toFloat(), paint)
        paint.shader = null
        RIPPLES.forEachIndexed { i, (cx, half) ->
            val y = shore + (4 + i * 5) * d
            paint.color = colors[i % colors.size]
            paint.alpha = 70 - i * 7
            c.drawRoundRect((cx - half) * width, y, (cx + half) * width, y + 1.2f * d, d, d, paint)
        }
        paint.alpha = 255
        paint.shader = fade
        c.drawRect(0f, shore, width.toFloat(), height.toFloat(), paint)
        paint.shader = null
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = refresh()

    override fun onDraw(c: Canvas) {
        if (colors.isEmpty()) return
        // Busur bercahaya: beberapa goresan lebar transparan lalu inti terang.
        line.shader = arcShader
        for ((w, a) in GLOW) {
            line.strokeWidth = w * d
            line.alpha = a
            c.drawArc(arch, 180f, 180f, false, line)
        }
        paint.alpha = (255 * (1f - collapse / 0.9f).coerceIn(0f, 1f)).toInt()
        for (p in puffs) {
            paint.shader = p.shader
            val drift = (if (p.x < width / 2f) -1 else 1) * 14 * d * collapse
            val save = c.save()
            c.translate(drift, 6 * d * collapse)
            c.drawCircle(p.x, p.y, p.r * 1.25f, paint)
            c.restoreToCount(save)
        }
        paint.shader = null
        paint.alpha = 255
        drawShore(c)
        for ((i, s) in STARS.withIndex()) {
            paint.color = colors[i % colors.size]
            paint.alpha = (255 * (1f - collapse / 0.6f).coerceIn(0f, 1f)).toInt()
            val x = s.first * width
            val y = s.second * height
            val k = (if (i % 2 == 0) 6f else 3.5f) * d
            star.rewind()
            star.moveTo(x, y - k)
            star.quadTo(x, y, x + k, y)
            star.quadTo(x, y, x, y + k)
            star.quadTo(x, y, x - k, y)
            star.quadTo(x, y, x, y - k)
            c.drawPath(star, paint)
        }
        paint.alpha = 255
        text.color = ThemeManager.current.colors.accent
        c.drawText(label, width / 2f, 154 * d, text)
    }

    private companion object {
        val GLOW = listOf(22f to 18, 14f to 34, 8f to 80, 4f to 255)
        // (pusat, setengah lebar) sebagai pecahan lebar layar.
        val RIPPLES = listOf(0.5f to 0.22f, 0.2f to 0.13f, 0.78f to 0.15f, 0.46f to 0.12f, 0.68f to 0.07f, 0.3f to 0.08f)
        val CLOUD = listOf(
            Triple(4f, -6f, 30f), Triple(34f, 6f, 26f), Triple(62f, 22f, 22f), Triple(14f, 22f, 36f),
            Triple(50f, 36f, 30f), Triple(92f, 36f, 18f),
        )
        val STARS = listOf(0.09f to 0.4f, 0.8f to 0.52f, 0.22f to 0.62f, 0.92f to 0.3f, 0.73f to 0.22f, 0.29f to 0.2f)
    }
}
