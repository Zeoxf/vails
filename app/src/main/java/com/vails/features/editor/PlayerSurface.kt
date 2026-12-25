package com.vails.features.editor

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.view.SurfaceView
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.effect.Presentation
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.SingleColorLut
import androidx.media3.exoplayer.ExoPlayer

/** Kanvas project: ukuran, fps, dan warna latar; null = mengikuti sumber. */
data class ProjectCanvas(val width: Int, val height: Int, val fps: Int, val color: Int) {
    companion object {
        @Volatile var active: ProjectCanvas? = null
    }
}

/**
 * Pemutar preview berbasis Media3 dengan nama fungsi seperti VideoView.
 * Warna/LUT/putar/crop diproses GPU pada resolusi penuh.
 */
class PlayerSurface(context: Context) : SurfaceView(context) {
    /** Merender warna lewat mesin ekspor, untuk dipanggang menjadi LUT. */
    var bake: ((Bitmap, EditState) -> Bitmap)? = null
    private var player: ExoPlayer? = null
    private var source: Uri? = null
    private var completion: (() -> Unit)? = null
    private var effects: List<Effect> = emptyList()
    private var lookKey: List<Any>? = null
    private var broken = false
    private var sourceAspect = 0f
    private var turn = 0
    private var crop = 0f

    fun setOnCompletionListener(listener: () -> Unit) { completion = listener }

    fun setVideoURI(uri: Uri) {
        source = uri
        broken = false
        sourceAspect = aspectOf(uri)
        val p = player ?: ExoPlayer.Builder(context).build().also { created ->
            player = created
            created.setVideoSurfaceView(this)
            created.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED) completion?.invoke()
                }

                override fun onPlayerError(error: PlaybackException) {
                    // Pipeline efek gagal di perangkat ini: kembali ke jalur preview lama.
                    if (broken || effects.isEmpty()) return
                    broken = true
                    applyEffects(emptyList())
                    created.prepare()
                }
            })
        }
        p.playWhenReady = false
        // Harus dipasang sebelum prepare() pertama agar bisa diubah saat diputar.
        p.setVideoEffects(effects)
        p.setMediaItem(MediaItem.fromUri(uri))
        p.prepare()
        requestLayout()
    }

    fun start() {
        val p = player ?: return
        if (p.playbackState == Player.STATE_ENDED) p.seekTo(0)
        p.play()
    }

    fun pause() { player?.pause() }
    fun seekTo(ms: Int) { player?.seekTo(ms.toLong()) }
    val currentPosition: Int get() = player?.currentPosition?.toInt() ?: 0
    val isPlaying: Boolean get() = player?.let { it.playWhenReady && it.playbackState != Player.STATE_ENDED } ?: false

    fun stopPlayback() {
        player?.release()
        player = null
        source = null
        lookKey = null
        effects = emptyList()
    }

    /** true = seluruh editan sudah ditangani GPU. null = tampilkan video asli. */
    fun look(state: EditState?): Boolean {
        if (state == null) {
            if (lookKey != null) { lookKey = null; turn = 0; crop = 0f; applyEffects(emptyList()) }
            return true
        }
        val spatial = state.fx.any { it.on && (it.type != "neonglow" || it.animated) } || state.overlay.isNotEmpty() || state.vignette ||
            state.exposureKeys.isNotEmpty() || state.contrastKeys.isNotEmpty() || state.saturationKeys.isNotEmpty()
        if (broken || spatial) return false
        val key = listOf<Any>(state.rotation, state.crop, state.filter, state.grade, state.lut,
            state.matrix(state.inMs).contentToString(), state.fx)
        if (key == lookKey) return true
        return runCatching {
            val next = effectsFor(state)
            turn = state.rotation
            lookKey = key
            applyEffects(next)
        }.isSuccess
    }

    /** Daftar efek yang sama untuk preview dan ekspor. */
    fun effectsFor(state: EditState): List<Effect> {
            val next = ArrayList<Effect>()
            if (state.rotation != 0) next.add(ScaleAndRotateTransformation.Builder()
                .setRotationDegrees(-state.rotation.toFloat()).build())
            val ratio = state.crop.split(":").mapNotNull { it.toIntOrNull() }
            crop = if (ratio.size == 2) ratio[0].toFloat() / ratio[1] else 0f
            if (crop > 0f) next.add(Presentation.createForAspectRatio(crop, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP))
            val plain = state.copy(rotation = 0, crop = "none", fx = emptyList())
            if (plain.changesPicture()) next.add(colorLut(plain))
            state.fx.filter { it.on && it.type == "neonglow" }.forEach { fx ->
                val values = fx.valuesAt(state.inMs)
                val params = ProFx.DEFS.getValue("neonglow").params.associateBy { it.id }
                fun value(id: String) = values[id] ?: params.getValue(id).default
                next.add(NeonGlowEffect(value("color").toInt(), value("radius"), value("power")))
            }
            return next
    }

    private fun colorLut(state: EditState): Effect {
        val n = 17
        fun level(i: Int) = i * 255 / (n - 1)
        val pixels = IntArray(n * n * n) { i ->
            android.graphics.Color.rgb(level(i % n), level(i / n % n), level(i / (n * n)))
        }
        val identity = Bitmap.createBitmap(pixels, n * n, n, Bitmap.Config.ARGB_8888)
        val out = requireNotNull(bake)(identity, state)
        check(out.width == n * n && out.height == n)
        val cube = Array(n) { r -> Array(n) { g -> IntArray(n) { b -> out.getPixel(r + g * n, b) } } }
        return SingleColorLut.createFromCube(cube)
    }

    private fun applyEffects(next: List<Effect>) {
        effects = next
        player?.let {
            it.setVideoEffects(next)
            it.seekTo(it.currentPosition)
        }
        requestLayout()
    }

    private fun aspectOf(uri: Uri): Float {
        val meta = MediaMetadataRetriever()
        return try {
            meta.setDataSource(context, uri)
            fun number(key: Int) = meta.extractMetadata(key)?.toFloatOrNull() ?: 0f
            val w = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            val h = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            when {
                w <= 0f || h <= 0f -> 0f
                number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0f -> h / w
                else -> w / h
            }
        } catch (e: Exception) {
            0f
        } finally {
            meta.release()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        var w = MeasureSpec.getSize(widthMeasureSpec)
        var h = MeasureSpec.getSize(heightMeasureSpec)
        fun fit(aspect: Float) {
            if (aspect <= 0f || w <= 0 || h <= 0) return
            if (w > h * aspect) w = (h * aspect).toInt() else h = (w / aspect).toInt()
        }
        ProjectCanvas.active?.let { fit(it.width.toFloat() / it.height) }
        var content = sourceAspect
        if (turn % 180 != 0 && content > 0f) content = 1f / content
        if (crop > 0f) content = crop
        fit(content)
        setMeasuredDimension(w, h)
    }
}
