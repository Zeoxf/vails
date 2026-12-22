package com.vails.features.editor

import android.content.Context
import android.media.*
import android.net.Uri
import java.nio.ByteOrder

object AudioAnalyzer {
    /** Dekode track audio pertama. Panggil di luar main thread. */
    fun analyze(context: Context, uri: Uri, durationMs: Long): LevelMeter {
        val source = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            source.setDataSource(context, uri, null)
            val track = (0 until source.trackCount).first {
                source.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/")
            }
            val format = source.getTrackFormat(track)
            source.selectTrack(track)
            val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!).also { codec = it }
            c.configure(format, null, null, 0)
            c.start()
            val meter = LevelMeter()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var idle = 0
            while (idle < 500) {
                if (!inputDone) {
                    val i = c.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val n = source.readSampleData(c.getInputBuffer(i)!!, 0)
                        inputDone = n < 0
                        c.queueInputBuffer(i, 0, n.coerceAtLeast(0), source.sampleTime.coerceAtLeast(0),
                            if (inputDone) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                        if (!inputDone) source.advance()
                    }
                }
                val o = c.dequeueOutputBuffer(info, 10_000)
                if (o < 0) { idle++; continue }
                idle = 0
                val buffer = c.getOutputBuffer(o)!!
                buffer.position(info.offset)
                buffer.limit(info.offset + info.size)
                val pcm = buffer.order(ByteOrder.nativeOrder()).asShortBuffer()
                val position = info.presentationTimeUs / (durationMs * 1000f)
                while (pcm.hasRemaining()) meter.add(pcm.get(), position)
                c.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return meter
            }
            error("dekoder macet")
        } finally {
            runCatching { codec?.release() }
            source.release()
        }
    }
}
