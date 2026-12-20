package com.vails.core.viewer

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * Waveform ringan: dekode audio ke PCM lewat MediaCodec dan ambil puncak per bucket.
 * Jalankan di thread kerja. Dibatasi [MAX_US] pertama agar cepat; null bila gagal/dibatalkan.
 */
object WaveformExtractor {
    const val MAX_US = 20L * 60L * 1_000_000L
    private const val TIMEOUT_US = 10_000L

    fun extract(context: Context, uri: Uri, buckets: Int = 240, cancelled: () -> Boolean = { false }): FloatArray? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            var track = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) { track = i; format = f; break }
            }
            if (track < 0 || format == null || !format.containsKey(MediaFormat.KEY_DURATION)) return null
            val totalUs = minOf(format.getLong(MediaFormat.KEY_DURATION), MAX_US)
            if (totalUs <= 0) return null

            extractor.selectTrack(track)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val peaks = FloatArray(buckets)
            var sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
            var channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
            var floatPcm = false
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false

            while (!outputDone && !cancelled()) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx)
                        val size = if (buf != null) extractor.readSampleData(buf, 0) else -1
                        if (size < 0 || extractor.sampleTime > totalUs) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val of = codec.outputFormat
                        if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) sampleRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        floatPcm = of.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            of.getInteger(MediaFormat.KEY_PCM_ENCODING) == PCM_FLOAT
                    }
                    outIdx >= 0 -> {
                        val out = codec.getOutputBuffer(outIdx)
                        if (out != null && info.size > 0) {
                            out.position(info.offset)
                            out.limit(info.offset + info.size)
                            out.order(ByteOrder.nativeOrder())
                            accumulate(out, floatPcm, channels.coerceAtLeast(1), sampleRate.coerceAtLeast(1), info.presentationTimeUs, totalUs, peaks)
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
            if (cancelled()) return null
            val max = peaks.maxOrNull() ?: 0f
            if (max <= 0f) return null
            return FloatArray(buckets) { peaks[it] / max }
        } catch (e: Exception) {
            return null
        } finally {
            try { codec?.stop() } catch (e: Exception) { }
            try { codec?.release() } catch (e: Exception) { }
            try { extractor.release() } catch (e: Exception) { }
        }
    }

    private const val PCM_FLOAT = 4 // AudioFormat.ENCODING_PCM_FLOAT

    private fun accumulate(
        buf: java.nio.ByteBuffer, floatPcm: Boolean, channels: Int, sampleRate: Int,
        startUs: Long, totalUs: Long, peaks: FloatArray,
    ) {
        val frames = if (floatPcm) buf.remaining() / (4 * channels) else buf.remaining() / (2 * channels)
        val fb = if (floatPcm) buf.asFloatBuffer() else null
        val sb = if (!floatPcm) buf.asShortBuffer() else null
        for (f in 0 until frames) {
            var peak = 0f
            for (c in 0 until channels) {
                val v = if (fb != null) abs(fb.get()) else abs(sb!!.get().toInt()) / 32768f
                if (v > peak) peak = v
            }
            val tUs = startUs + f * 1_000_000L / sampleRate
            val idx = (tUs.toDouble() / totalUs * peaks.size).toInt()
            if (idx in peaks.indices && peak > peaks[idx]) peaks[idx] = peak
        }
    }
}
