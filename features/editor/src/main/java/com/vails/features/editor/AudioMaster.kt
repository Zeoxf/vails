package com.vails.features.editor

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer
import java.nio.channels.FileChannel
import kotlin.math.abs

/** Normalisasi puncak ke -1 dBFS + fade, hasil WAV 16-bit. */
object AudioMaster {
    /** Penguatan dibatasi 8x agar derau pada rekaman hening tidak meledak. */
    fun gain(peak: Float) = if (peak <= 0f) 1f else minOf(8f, .891f / peak)

    fun fade(posMs: Long, lengthMs: Long, fadeMs: Long): Float =
        if (fadeMs <= 0) 1f else (minOf(posMs, lengthMs - posMs).toFloat() / fadeMs).coerceIn(0f, 1f)

    fun wavHeader(rate: Int, channels: Int, bytes: Int): ByteArray =
        ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + bytes); put("WAVEfmt ".toByteArray())
            putInt(16); putShort(1); putShort(channels.toShort()); putInt(rate)
            putInt(rate * channels * 2); putShort((channels * 2).toShort()); putShort(16)
            put("data".toByteArray()); putInt(bytes)
        }.array()

    /** Track kedua: PCM acak-akses; [offsetUs] dihitung pada waktu media utama. */
    class Track(private val pcm: ShortBuffer, private val rate: Int, private val channels: Int,
                private val offsetUs: Long, private val volume: Float) {
        fun at(us: Long, channel: Int): Float {
            if (us < offsetUs) return 0f
            val i = (us - offsetUs) * rate / 1_000_000 * channels + minOf(channel, channels - 1)
            return if (i < pcm.limit()) pcm.get(i.toInt()) * volume else 0f
        }
    }

    /** Dekode ke berkas sementara lalu di-map, agar lagu panjang tidak memenuhi heap. */
    private fun load(context: Context, uri: Uri, temp: File, offsetUs: Long, volume: Float): Track {
        var rate = 0
        var channels = 0
        RandomAccessFile(temp, "rw").use { file ->
            file.setLength(0)
            AudioAnalyzer.decode(context, uri) { pcm, _, r, c ->
                rate = r; channels = c
                val chunk = ByteBuffer.allocate(pcm.remaining() * 2).order(ByteOrder.nativeOrder())
                chunk.asShortBuffer().put(pcm)
                file.write(chunk.array())
                check(file.length() < 400L shl 20) { "track 2 terlalu panjang" }
            }
            check(rate > 0 && file.length() > 0) { "track 2 kosong" }
            val map = file.channel.map(FileChannel.MapMode.READ_ONLY, 0, file.length())
            return Track(map.order(ByteOrder.nativeOrder()).asShortBuffer(), rate, channels, offsetUs, volume)
        }
    }

    /** Panggil [block] (sampel, waktu µs, kanal, rate, jumlah kanal) untuk tiap sampel di rentang. */
    private fun range(context: Context, uri: Uri, from: Long, to: Long, block: (Short, Long, Int, Int, Int) -> Unit) =
        AudioAnalyzer.decode(context, uri) { pcm: ShortBuffer, timeUs, rate, channels ->
            var i = 0
            while (pcm.hasRemaining()) {
                val sample = pcm.get()
                val us = timeUs + (i / channels) * 1_000_000L / rate
                if (us >= from * 1000 && us < to * 1000) block(sample, us, i % channels, rate, channels)
                i++
            }
        }

    fun export(context: Context, uri: Uri, from: Long, to: Long, fadeMs: Long, out: File,
               second: Uri? = null, offsetMs: Long = 0, volume: Float = .5f) {
        val temp = File(out.path + ".t2")
        try {
            val track = second?.let { load(context, it, temp, offsetMs * 1000, volume) }
            fun mix(s: Short, us: Long, channel: Int) = s + (track?.at(us, channel) ?: 0f)
            var peak = 0f
            range(context, uri, from, to) { s, us, ch, _, _ -> peak = maxOf(peak, abs(mix(s, us, ch) / 32768f)) }
            val gain = gain(peak)
            var rate = 0
            var channels = 0
            var bytes = 0L
            RandomAccessFile(out, "rw").use { file ->
                file.setLength(0)
                file.write(ByteArray(44))
                val block = ByteArray(8192)
                var used = 0
                range(context, uri, from, to) { s, us, ch, r, c ->
                    rate = r; channels = c
                    val v = (mix(s, us, ch) * gain * fade(us / 1000 - from, to - from, fadeMs)).toInt().coerceIn(-32768, 32767)
                    block[used++] = v.toByte()
                    block[used++] = (v shr 8).toByte()
                    bytes += 2
                    check(bytes < Int.MAX_VALUE - 64) { "audio terlalu panjang" }
                    if (used == block.size) { file.write(block); used = 0 }
                }
                check(bytes > 0) { "tidak ada audio di rentang ini" }
                file.write(block, 0, used)
                file.seek(0)
                file.write(wavHeader(rate, channels, bytes.toInt()))
            }
        } finally {
            temp.delete()
        }
    }
}
