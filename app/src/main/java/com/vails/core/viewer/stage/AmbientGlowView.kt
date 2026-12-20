package com.vails.core.viewer.stage

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.provider.Settings
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * Ambient cover glow (§4.3): radial gradient di belakang sampul, alfa 0.35 → 0, berdenyut halus 6 dtk dan
 * ikut amplitudo. Denyut hanya jalan saat audio diputar; ANIMATOR_DURATION_SCALE = 0 → gambar statis.
 * Latar halaman tetap colors.background; view ini hanya menambah cahaya.
 */
class AmbientGlowView(context: Context) : View(context) {

    var glowColor: Int = 0xFF7C8CFF.toInt()
        set(v) { field = v; invalidate() }

    /** 0..1, amplitudo puncak waveform di posisi putar. */
    var amplitude: Float = 0f
        set(v) { field = v.coerceIn(0f, 1f) }

    private var playing = false
    private var phase = 0f
    private var animator: ValueAnimator? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    fun setPlaying(value: Boolean) {
        playing = value
        updateAnimator()
    }

    private fun animatorScale(): Float = try {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    } catch (e: Exception) { 1f }

    private fun updateAnimator() {
        val should = playing && isAttachedToWindow && animatorScale() > 0f
        if (should) {
            if (animator != null) return
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = PERIOD_MS
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener { phase = it.animatedFraction; invalidate() }
                start()
            }
        } else {
            animator?.cancel()
            animator = null
            phase = 0f
            invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateAnimator()
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val pulse = 0.5f + 0.5f * sin(2.0 * PI * phase).toFloat()          // 0..1 per 6 dtk
        val energy = 0.5f * pulse + 0.5f * amplitude                         // denyut + amplitudo
        val radius = min(w, h) / 2f * (1f + 0.06f * energy)
        val alpha = (BASE_ALPHA * (0.8f + 0.2f * energy) * 255f).toInt().coerceIn(0, 255)
        val inner = (alpha shl 24) or (glowColor and 0x00FFFFFF)
        val outer = glowColor and 0x00FFFFFF
        paint.shader = RadialGradient(w / 2f, h / 2f, radius, intArrayOf(inner, outer), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(w / 2f, h / 2f, radius, paint)
    }

    companion object {
        const val PERIOD_MS = 6000L
        const val BASE_ALPHA = 0.35f
    }
}
