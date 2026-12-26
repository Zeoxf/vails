package com.vails.features.converter.exec

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile

/** Decoder PCM 16-bit dari trek audio pertama (audio atau video). Mendukung trim [inUs, outUs). */
internal class PcmSource(
    private val ctx: EngineContext,
    private val inUs: Long,
    private val outUs: Long,
) : AutoCloseable {
    private val extractor = MediaExtractor()
    private lateinit var decoder: MediaCodec
    private val info = MediaCodec.BufferInfo()
    private var inputDone = false
    private var outputDone = false
    var sampleRate = 0
        private set
    var channels = 0
        private set

    init {
        // Gagal di sini berarti use {} tidak pernah dimasuki: lepas sendiri.
        try {
            extractor.setDataSource(ctx.context, ctx.inputs.first().uri, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw EngineFailure("Tidak ada trek audio")
            extractor.selectTrack(track)
            val fmt = extractor.getTrackFormat(track)
            sampleRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            if (inUs > 0) extractor.seekTo(inUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            decoder = try {
                // Disimpan sebelum configure agar ikut dilepas bila configure/start gagal.
                MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
                    .also { decoder = it; it.configure(fmt, null, null, 0); it.start() }
            } catch (e: Exception) { throw EngineFailure("Codec audio tidak didukung perangkat ini: ${e.message}") }
        } catch (t: Throwable) {
            release()
            throw t
        }
    }

    private fun release() {
        if (::decoder.isInitialized) runCatching { decoder.release() }
        runCatching { extractor.release() }
    }

    /** Potongan PCM berikutnya, atau null bila selesai. */
    fun next(): ByteArray? {
        while (!outputDone) {
            ctx.control.checkpoint()
            if (!inputDone) {
                val i = decoder.dequeueInputBuffer(5_000)
                if (i >= 0) {
                    val buf = decoder.getInputBuffer(i)!!
                    val size = extractor.readSampleData(buf, 0)
                    val t = extractor.sampleTime
                    if (size < 0 || (outUs > 0 && t >= outUs)) {
                        decoder.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        decoder.queueInputBuffer(i, 0, size, t, 0)
                        extractor.advance()
                    }
                }
            }
            val o = decoder.dequeueOutputBuffer(info, 5_000)
            when {
                o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> decoder.outputFormat.let {
                    sampleRate = it.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = it.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                }
                o >= 0 -> {
                    val out = ByteArray(info.size)
                    decoder.getOutputBuffer(o)!!.also { it.position(info.offset); it.get(out) }
                    decoder.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    if (out.isNotEmpty()) return out
                }
            }
        }
        return null
    }

    override fun close() {
        try { decoder.stop() } catch (e: Exception) { }
        release()
    }
}

/** Tulis PCM ke WAV, atau enkode AAC-LC ke M4A/ADTS. */
internal object NativeAudio {
    fun toWav(ctx: EngineContext, inUs: Long, outUs: Long) {
        PcmSource(ctx, inUs, outUs).use { src ->
            var total = 0L
            var rate = 0; var ch = 0
            FileOutputStream(ctx.part).use { out ->
                out.write(ByteArray(44)) // diganti setelah ukuran data diketahui
                while (true) {
                    val chunk = src.next() ?: break
                    rate = src.sampleRate; ch = src.channels
                    out.write(chunk); total += chunk.size
                }
            }
            if (total == 0L) throw EngineFailure("Tidak ada audio pada rentang itu")
            RandomAccessFile(ctx.part, "rw").use { it.write(AudioFormats.wavHeader(total, rate, ch)) }
        }
    }

    fun toAac(ctx: EngineContext, inUs: Long, outUs: Long, adts: Boolean) {
        val kbps = (ctx.preset.params["bitrateKbps"]?.toIntOrNull() ?: 128).coerceIn(32, 320)
        PcmSource(ctx, inUs, outUs).use { src ->
            var encoder: MediaCodec? = null
            var muxer: MediaMuxer? = null
            var out: FileOutputStream? = null
            var track = -1
            var samples = 0L
            val info = MediaCodec.BufferInfo()

            fun drain(end: Boolean) {
                val enc = encoder ?: return
                while (true) {
                    val o = enc.dequeueOutputBuffer(info, if (end) 10_000 else 0)
                    when {
                        o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED && !adts -> { track = muxer!!.addTrack(enc.outputFormat); muxer!!.start() }
                        o >= 0 -> {
                            val buf = enc.getOutputBuffer(o)!!
                            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                                buf.position(info.offset); buf.limit(info.offset + info.size)
                                if (adts) {
                                    val frame = ByteArray(info.size).also { buf.get(it) }
                                    out!!.write(AudioFormats.adtsHeader(info.size, src.sampleRate, src.channels)); out!!.write(frame)
                                } else muxer!!.writeSampleData(track, buf, info)
                            }
                            enc.releaseOutputBuffer(o, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                        }
                        o == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!end) return
                    }
                }
            }

            try {
                while (true) {
                    val chunk = src.next() ?: break
                    if (encoder == null) {
                        if (src.channels > 2) throw EngineFailure("Audio ${src.channels} kanal belum didukung encoder bawaan (maks. stereo)")
                        val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, src.sampleRate, src.channels).apply {
                            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                            setInteger(MediaFormat.KEY_BIT_RATE, kbps * 1000)
                            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
                        }
                        encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).also { it.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); it.start() }
                        if (adts) { AudioFormats.adtsRateIndex(src.sampleRate); out = FileOutputStream(ctx.part) }
                        else muxer = MediaMuxer(ctx.part.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                    }
                    var off = 0
                    while (off < chunk.size) {
                        ctx.control.checkpoint()
                        val enc = encoder!!
                        val i = enc.dequeueInputBuffer(10_000)
                        if (i < 0) { drain(false); continue }
                        val buf = enc.getInputBuffer(i)!!
                        val n = minOf(buf.capacity(), chunk.size - off)
                        buf.clear(); buf.put(chunk, off, n)
                        enc.queueInputBuffer(i, 0, n, samples * 1_000_000L / src.sampleRate, 0)
                        samples += n / (2 * src.channels); off += n
                        drain(false)
                    }
                }
                val enc = encoder ?: throw EngineFailure("Tidak ada audio pada rentang itu")
                while (true) {
                    val i = enc.dequeueInputBuffer(10_000)
                    if (i >= 0) { enc.queueInputBuffer(i, 0, 0, samples * 1_000_000L / src.sampleRate, MediaCodec.BUFFER_FLAG_END_OF_STREAM); break }
                    drain(false)
                }
                drain(true)
            } finally {
                try { encoder?.stop() } catch (e: Exception) { }
                runCatching { encoder?.release() }
                try { muxer?.stop() } catch (e: Exception) { }
                runCatching { muxer?.release() }
                out?.close()
            }
        }
    }
}
