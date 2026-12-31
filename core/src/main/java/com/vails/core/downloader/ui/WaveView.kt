package com.vails.core.downloader.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Shader
import android.os.SystemClock
import android.provider.Settings
import android.util.AttributeSet
import android.view.View
import android.view.ViewTreeObserver
import kotlin.math.PI
import kotlin.math.sin

/** Gelombang gradasi di atas pratinjau antrean. Path dan shader dibuat sekali per ukuran, 30 fps. */
class WaveView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    /** [period] relatif lebar kartu; [speed] periode per detik (negatif = ke kiri). */
    private class Layer(
        val color: Int, val period: Float, val speed: Float, val base: Float,
        val amp: Float, val alpha: Int, val pulse: Float,
    ) {
        val path = Path()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        var length = 0f
    }

    private val layers = listOf(
        Layer(0xFF4EE6D8.toInt(), 1.30f, 0.16f, 0.42f, 0.10f, 100, 1.3f), // teal
        Layer(0xFF35C8FF.toInt(), 0.95f, 0.25f, 0.55f, 0.08f, 80, 1.9f),  // cyan
        Layer(0xFF4F7CFF.toInt(), 1.60f, -0.09f, 0.33f, 0.12f, 75, 0.9f), // biru
        Layer(0xFF9B5CFF.toInt(), 1.15f, 0.12f, 0.64f, 0.09f, 105, 1.1f), // purple
    )

    private var active = false
    private var level = 0f
    private var time = 0f
    private var lastFrame = 0L
    private var scheduled = false
    private var reduced = false
    private val visibleRect = Rect()
    private val frame = Runnable { step() }
    private val preDraw = ViewTreeObserver.OnPreDrawListener { resume(); true }

    fun setActive(value: Boolean) {
        if (value == active) return // update progres tidak mengulang animasi
        active = value
        readMotion()
        resume()
    }

    private fun readMotion() {
        reduced = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }

    private val target get() = if (active) 1f else 0f
    private fun onScreen() = isShown && windowVisibility == VISIBLE && getGlobalVisibleRect(visibleRect)
    private fun needsFrames() = if (reduced) level != target else active || level > 0f

    private fun resume() {
        if (scheduled || !isAttachedToWindow || !needsFrames() || !onScreen()) return
        scheduled = true
        lastFrame = SystemClock.uptimeMillis()
        postOnAnimation(frame)
    }

    private fun pause() {
        removeCallbacks(frame)
        scheduled = false
    }

    private fun step() {
        scheduled = false
        if (!onScreen()) return // preDraw melanjutkan saat kartu terlihat lagi
        val now = SystemClock.uptimeMillis()
        val dt = (now - lastFrame).coerceIn(0L, 100L) / 1000f
        lastFrame = now
        if (reduced) {
            level = target // statis, tanpa gerak
        } else {
            time += dt
            level = if (active) minOf(1f, level + dt / 0.6f) else maxOf(0f, level - dt / 0.9f)
        }
        invalidate()
        if (needsFrames()) {
            scheduled = true
            postOnAnimationDelayed(frame, 33L)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (w <= 0 || h <= 0) return
        for (l in layers) {
            l.length = w * l.period
            l.paint.shader = LinearGradient(
                0f, 0f, l.length, 0f,
                intArrayOf(l.color and 0x00FFFFFF, l.color, l.color and 0x00FFFFFF), null, Shader.TileMode.REPEAT,
            )
            l.path.reset()
            l.path.moveTo(-l.length, h.toFloat())
            var x = -l.length
            val end = w + l.length
            while (x < end + 12f) {
                l.path.lineTo(x, h * (l.base + l.amp * sin(2 * PI.toFloat() * x / l.length)))
                x += 12f
            }
            l.path.lineTo(x, h.toFloat())
            l.path.close()
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (level <= 0f) return
        val eased = level * level * (3f - 2f * level)
        for (l in layers) {
            val fade = 0.65f + 0.35f * sin(time * l.pulse + l.period * 4f)
            l.paint.alpha = (l.alpha * eased * fade).toInt()
            var shift = (time * l.speed) % 1f
            if (shift < 0f) shift += 1f
            canvas.save()
            canvas.translate(shift * l.length, 0f)
            canvas.drawPath(l.path, l.paint)
            canvas.restore()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        readMotion()
        viewTreeObserver.addOnPreDrawListener(preDraw)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnPreDrawListener(preDraw)
        pause()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) {
            readMotion()
            resume()
        } else {
            pause()
        }
    }
}
