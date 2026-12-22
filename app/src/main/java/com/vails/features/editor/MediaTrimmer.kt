package com.vails.features.editor

import android.content.Context
import android.media.*
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer

/** Trim tanpa re-encode; titik awal mundur ke keyframe terdekat. */
object MediaTrimmer {
    private fun meta(context: Context, uri: Uri, key: Int): String? {
        val r = MediaMetadataRetriever()
        return try { r.setDataSource(context, uri); r.extractMetadata(key) } finally { r.release() }
    }

    fun durationMs(context: Context, uri: Uri) =
        meta(context, uri, MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L

    /** @return true bila hasil memuat video. */
    fun trim(context: Context, uri: Uri, inMs: Long, outMs: Long, out: File): Boolean {
        val source = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            source.setDataSource(context, uri, null)
            val m = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).also { muxer = it }
            val tracks = HashMap<Int, Int>()
            var video = false
            var size = 4 shl 20
            for (i in 0 until source.trackCount) {
                val f = source.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (!mime.startsWith("video/") && !mime.startsWith("audio/")) continue
                video = video || mime.startsWith("video/")
                if (f.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) size = maxOf(size, f.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                tracks[i] = m.addTrack(f)
                source.selectTrack(i)
            }
            if (video) meta(context, uri, MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull()?.let { m.setOrientationHint(it) }
            m.start()
            source.seekTo(inMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val start = source.sampleTime
            val buffer = ByteBuffer.allocate(size)
            val info = MediaCodec.BufferInfo()
            while (true) {
                val time = source.sampleTime
                val n = source.readSampleData(buffer, 0)
                if (n < 0 || time > outMs * 1000 + 1_000_000) break
                if (time <= outMs * 1000) {
                    val flags = if (source.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                    info.set(0, n, (time - start).coerceAtLeast(0), flags)
                    m.writeSampleData(tracks.getValue(source.sampleTrackIndex), buffer, info)
                }
                source.advance()
            }
            m.stop()
            return video
        } finally {
            runCatching { muxer?.release() }
            source.release()
        }
    }
}
