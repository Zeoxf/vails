package com.vails.features.editor

import kotlin.math.*

/** Akumulasi puncak per kolom waveform serta puncak/RMS total dari PCM 16-bit. */
class LevelMeter(columns: Int = 200) {
    val peaks = FloatArray(columns)
    private var sum = 0.0
    private var count = 0L
    private var peak = 0f

    /** [position] = letak sampel dalam berkas, 0..1. */
    fun add(sample: Short, position: Float) {
        val v = abs(sample / 32768f)
        val i = (position * peaks.size).toInt().coerceIn(0, peaks.size - 1)
        peaks[i] = max(peaks[i], v)
        peak = max(peak, v)
        sum += v.toDouble() * v
        count++
    }

    private fun db(v: Double) = (20 * log10(max(v, 1e-5))).toFloat()
    val peakDb get() = db(peak.toDouble())
    val rmsDb get() = db(if (count == 0L) 0.0 else sqrt(sum / count))
}
