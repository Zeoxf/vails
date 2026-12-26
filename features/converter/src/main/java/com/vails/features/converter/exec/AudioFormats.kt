package com.vails.features.converter.exec

/** Header biner murni (tanpa Android) supaya mudah diuji. */
object AudioFormats {
    private val ADTS_RATES = intArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)

    fun adtsRateIndex(sampleRate: Int): Int = ADTS_RATES.indexOf(sampleRate).also {
        if (it < 0) throw EngineFailure("Sample rate $sampleRate tidak didukung ADTS")
    }

    /** Header ADTS 7 byte untuk satu frame AAC-LC berukuran [payloadLen] (tanpa header). */
    fun adtsHeader(payloadLen: Int, sampleRate: Int, channels: Int): ByteArray {
        val len = payloadLen + 7
        val idx = adtsRateIndex(sampleRate)
        return byteArrayOf(
            0xFF.toByte(), 0xF1.toByte(),
            ((1 shl 6) or (idx shl 2) or (channels shr 2)).toByte(),
            (((channels and 3) shl 6) or (len shr 11)).toByte(),
            ((len shr 3) and 0xFF).toByte(),
            (((len and 7) shl 5) or 0x1F).toByte(),
            0xFC.toByte(),
        )
    }

    /** Header WAV PCM 16-bit little-endian (44 byte). */
    fun wavHeader(dataLen: Long, sampleRate: Int, channels: Int): ByteArray {
        val byteRate = sampleRate * channels * 2
        fun le32(v: Long) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())
        fun le16(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte())
        return "RIFF".toByteArray() + le32(36 + dataLen) + "WAVEfmt ".toByteArray() + le32(16) + le16(1) + le16(channels) +
            le32(sampleRate.toLong()) + le32(byteRate.toLong()) + le16(channels * 2) + le16(16) + "data".toByteArray() + le32(dataLen)
    }
}
