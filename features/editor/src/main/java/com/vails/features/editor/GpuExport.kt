package com.vails.features.editor

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.vails.contract.ExportProgress
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Render video lewat Media3 Transformer: decode, efek, dan encode semuanya di hardware. */
object GpuExport {
    @Volatile var lastError = ""

    /** Keterangan untuk layar ekspor. */
    @Volatile var note = ""

    /** Hanya editan yang benar-benar didukung; sisanya tetap lewat FFmpeg. */
    fun supports(s: EditState): Boolean {
        val basic = s.copy(inMs = 0, outMs = 0, rotation = 0, crop = "none", filter = EditState().filter,
            grade = EditState().grade, lut = "", exposure = EditState().exposure, contrast = EditState().contrast,
            saturation = EditState().saturation, fx = emptyList())
        val canvas = ProjectCanvas.active
        return basic == EditState() &&
            (canvas == null || canvas.color == android.graphics.Color.BLACK)
    }

    /** Dipanggil dari thread kerja; Transformer sendiri berjalan di thread utama. */
    fun run(context: Context, uri: Uri, state: EditState, endMs: Long, effects: List<Effect>, bitrate: Int, out: File) {
        lastError = ""
        val main = Handler(Looper.getMainLooper())
        val done = CountDownLatch(1)
        var failure: Exception? = null
        var transformer: Transformer? = null
        val length = (endMs - state.inMs).coerceAtLeast(1)
        var last = -1
        var moved = android.os.SystemClock.uptimeMillis()
        val poll = object : Runnable {
            override fun run() {
                val t = transformer ?: return
                val holder = ProgressHolder()
                if (t.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                    ExportProgress.millis = length * holder.progress / 100
                    if (holder.progress != last) { last = holder.progress; moved = android.os.SystemClock.uptimeMillis() }
                }
                // Tidak maju 90 detik = perangkat macet; hentikan, jangan menunggu selamanya.
                if (android.os.SystemClock.uptimeMillis() - moved > 300_000) {
                    t.cancel()
                    failure = IllegalStateException("render tidak bergerak")
                    done.countDown()
                } else if (done.count > 0) main.postDelayed(this, 300)
            }
        }
        main.post {
            try {
                val encoder = DefaultEncoderFactory.Builder(context)
                    .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(bitrate).build()).build()
                val t = Transformer.Builder(context).setVideoMimeType(MimeTypes.VIDEO_H264).setEncoderFactory(encoder)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) { done.countDown() }
                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            failure = exportException
                            done.countDown()
                        }
                    }).build()
                val clip = MediaItem.ClippingConfiguration.Builder().setStartPositionMs(state.inMs).setEndPositionMs(endMs).build()
                val item = EditedMediaItem.Builder(MediaItem.Builder().setUri(uri).setClippingConfiguration(clip).build())
                    .setEffects(Effects(emptyList(), effects)).build()
                t.start(item, out.path)
                transformer = t
                main.post(poll)
            } catch (e: Exception) {
                failure = e
                done.countDown()
            }
        }
        if (!done.await(2, TimeUnit.HOURS)) failure = IllegalStateException("terlalu lama")
        main.post { main.removeCallbacks(poll) }
        failure?.let {
            lastError = " (GPU: ${(it as? ExportException)?.errorCode ?: it.message})"
            throw it
        }
        check(out.length() > 0) { "hasil kosong" }
    }

    fun presentation(canvas: ProjectCanvas?): Effect? =
        canvas?.let { Presentation.createForWidthAndHeight(it.width, it.height, Presentation.LAYOUT_SCALE_TO_FIT) }
}
