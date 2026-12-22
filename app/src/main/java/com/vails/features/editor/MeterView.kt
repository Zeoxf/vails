package com.vails.features.editor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View

/** Waveform puncak + batang Peak dan RMS (skala -60..0 dBFS). */
class MeterView(context: Context, private val meter: LevelMeter) : View(context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11 * d }

    override fun onDraw(canvas: Canvas) {
        val wave = height * .6f
        val step = width.toFloat() / meter.peaks.size
        paint.color = Color.rgb(70, 140, 220)
        meter.peaks.forEachIndexed { i, p ->
            val half = maxOf(d / 2, p * wave / 2)
            canvas.drawRect(i * step, wave / 2 - half, i * step + step * .7f, wave / 2 + half, paint)
        }
        val row = (height - wave) / 2
        listOf("Peak" to meter.peakDb, "RMS" to meter.rmsDb).forEachIndexed { i, (name, db) ->
            val top = wave + i * row + 2 * d
            val left = 40 * d
            paint.color = Color.GRAY
            canvas.drawText(name, 0f, top + row * .6f, paint)
            paint.color = when { db > -1f -> Color.rgb(230, 70, 70); db > -9f -> Color.rgb(220, 160, 50); else -> Color.rgb(70, 170, 130) }
            canvas.drawRect(left, top, left + ((db + 60f) / 60f).coerceIn(0f, 1f) * (width - left), top + row - 4 * d, paint)
        }
    }
}
