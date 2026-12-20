package com.vails.core.viewer

import android.content.Context
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Surface

/** Pembungkus MediaPlayer (video & audio): putar/jeda, seek, kecepatan, loop (satu/A-B). Semua dari main thread. */
class PlayerController(private val context: Context, private val listener: Listener) {

    interface Listener {
        fun onPrepared(durationMs: Int, videoWidth: Int, videoHeight: Int)
        fun onProgress(positionMs: Int)
        fun onPlayingChanged(playing: Boolean)
        fun onSeekComplete(positionMs: Int)
        fun onCompleted()
        fun onError(message: String)
    }

    enum class LoopMode(val label: String) { OFF("Ulang: mati"), ONE("Ulang: satu"), AB("Loop A-B") }

    private val main = Handler(Looper.getMainLooper())
    private var mp: MediaPlayer? = null
    private var prepared = false
    private var wantPlay = false
    private var released = false
    private var pendingSeekMs = -1

    var speed = 1f
        private set
    var loopMode = LoopMode.OFF
        private set
    var pointA = -1
        private set
    var pointB = -1
        private set
    var durationMs = 0
        private set

    val isPlaying: Boolean get() = prepared && (mp?.isPlaying == true)
    val positionMs: Int get() = if (prepared) mp?.currentPosition ?: 0 else 0

    private val ticker = object : Runnable {
        override fun run() {
            val p = mp ?: return
            if (prepared && !released) {
                val pos = p.currentPosition
                if (loopMode == LoopMode.AB && pointA >= 0 && pointB > pointA && pos >= pointB && p.isPlaying) {
                    seekTo(pointA)
                } else {
                    listener.onProgress(pos)
                }
            }
            main.postDelayed(this, TICK_MS)
        }
    }

    fun load(uri: Uri, surface: Surface?, startMs: Int = 0) {
        release()
        released = false
        prepared = false
        pendingSeekMs = startMs
        val p = MediaPlayer()
        mp = p
        try {
            p.setDataSource(context, uri)
            surface?.let { p.setSurface(it) }
            p.setOnPreparedListener { m ->
                prepared = true
                durationMs = m.duration.coerceAtLeast(0)
                if (loopMode == LoopMode.ONE) m.isLooping = true
                listener.onPrepared(durationMs, m.videoWidth, m.videoHeight)
                if (pendingSeekMs > 0) seekTo(pendingSeekMs)
                pendingSeekMs = -1
                if (wantPlay) startInternal()
                main.removeCallbacks(ticker)
                main.post(ticker)
            }
            p.setOnSeekCompleteListener { m -> listener.onSeekComplete(m.currentPosition) }
            p.setOnCompletionListener {
                listener.onPlayingChanged(false)
                listener.onCompleted()
            }
            p.setOnErrorListener { _, what, extra ->
                listener.onError("Pemutar gagal (what=$what, extra=$extra)")
                true
            }
            p.prepareAsync()
        } catch (e: Exception) {
            listener.onError("Tidak bisa membuka media: ${e.message}")
        }
    }

    fun attachSurface(surface: Surface?) {
        try {
            mp?.setSurface(surface)
        } catch (e: IllegalStateException) {
            // pemutar sudah dilepas
        }
    }

    fun play() {
        wantPlay = true
        if (prepared) startInternal()
    }

    fun pause() {
        wantPlay = false
        if (prepared && mp?.isPlaying == true) {
            mp?.pause()
            listener.onPlayingChanged(false)
        }
    }

    fun toggle() = if (isPlaying) pause() else play()

    private fun startInternal() {
        val p = mp ?: return
        applySpeed(p)
        p.start()
        listener.onPlayingChanged(true)
    }

    fun seekTo(ms: Int) {
        val p = mp ?: return
        if (!prepared) { pendingSeekMs = ms; return }
        val target = ms.coerceIn(0, durationMs.coerceAtLeast(0))
        if (Build.VERSION.SDK_INT >= 26) p.seekTo(target.toLong(), MediaPlayer.SEEK_CLOSEST) else p.seekTo(target)
        listener.onProgress(target)
    }

    fun seekBy(deltaMs: Long) = seekTo((positionMs + deltaMs).toInt())

    /** Kecepatan hanya diterapkan ke pemutar yang sedang jalan (menghindari auto-play di beberapa perangkat). */
    fun changeSpeed(value: Float) {
        speed = value.coerceIn(0.25f, 4f)
        val p = mp ?: return
        if (prepared && p.isPlaying) applySpeed(p)
    }

    private fun applySpeed(p: MediaPlayer) {
        if (Build.VERSION.SDK_INT < 23) return
        try {
            p.playbackParams = (p.playbackParams ?: PlaybackParams()).setSpeed(speed)
        } catch (e: Exception) {
            // Beberapa codec/perangkat tidak mendukung kecepatan; abaikan.
        }
    }

    fun changeLoopMode(mode: LoopMode) {
        loopMode = mode
        mp?.let { if (prepared) it.isLooping = (mode == LoopMode.ONE) }
    }

    /** Siklus: titik A -> titik B -> hapus. Mengembalikan teks status untuk UI. */
    fun markAB(): String {
        val pos = positionMs
        return when {
            pointA >= 0 && pointB >= 0 -> {
                clearAB()
                "A-B dihapus"
            }
            pointA < 0 -> {
                pointA = pos; pointB = -1
                if (loopMode == LoopMode.AB) loopMode = LoopMode.OFF
                "A = " + TimeLabel.clock(pos.toLong())
            }
            pos > pointA + MIN_AB_MS -> {
                pointB = pos
                loopMode = LoopMode.AB
                "A-B: " + TimeLabel.clock(pointA.toLong()) + " – " + TimeLabel.clock(pointB.toLong())
            }
            else -> "B harus setelah A"
        }
    }

    /** Atur rentang A-B langsung (gagang di waveform). Rentang terlalu pendek diabaikan. */
    fun setAB(a: Int, b: Int) {
        if (b <= a + MIN_AB_MS) return
        pointA = a.coerceAtLeast(0)
        pointB = b
        loopMode = LoopMode.AB
    }

    fun setClip(inMs: Long?, outMs: Long?) {
        if (inMs != null) pointA = inMs.toInt()
        if (outMs != null) pointB = outMs.toInt()
        if (pointA >= 0 && pointB > pointA) loopMode = LoopMode.AB
    }

    fun clearAB() {
        pointA = -1
        pointB = -1
        if (loopMode == LoopMode.AB) loopMode = LoopMode.OFF
    }

    fun release() {
        released = true
        main.removeCallbacks(ticker)
        prepared = false
        mp?.let {
            try { it.setOnPreparedListener(null); it.setOnCompletionListener(null); it.setOnErrorListener(null) } catch (e: Exception) { }
            try { it.release() } catch (e: Exception) { }
        }
        mp = null
    }

    companion object {
        private const val TICK_MS = 100L
        private const val MIN_AB_MS = 300
    }
}

/** Format waktu ringan untuk label UI (mm:ss atau h:mm:ss). */
object TimeLabel {
    fun clock(ms: Long): String = com.vails.contract.TimeFormat.clock(ms)
}
