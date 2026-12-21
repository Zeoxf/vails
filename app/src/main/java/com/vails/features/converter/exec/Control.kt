package com.vails.features.converter.exec

import android.content.Context
import com.vails.features.converter.probe.ExecutionTier
import com.vails.features.converter.probe.ProbeResult
import com.vails.contract.ConversionPreset
import java.io.File

class CancelledByUser : RuntimeException("Dibatalkan")

/** Kegagalan engine. [retryable] = aman diulang (I/O sementara), bukan kesalahan format. */
class EngineFailure(message: String, val retryable: Boolean = false) : Exception(message)

/** Pause/resume/cancel kooperatif: engine memanggil [checkpoint] di sela pekerjaan. */
class JobControl {
    private val lock = Object()
    @Volatile private var paused = false
    @Volatile var cancelled = false
        private set

    val isPaused get() = paused
    fun pause() { paused = true }
    fun resume() = synchronized(lock) { paused = false; lock.notifyAll() }
    fun cancel() = synchronized(lock) { cancelled = true; lock.notifyAll() }

    fun checkpoint() {
        synchronized(lock) { while (paused && !cancelled) lock.wait() }
        if (cancelled) throw CancelledByUser()
    }
}

/** Penjaga ruang: tolak lebih awal bila ruang kosong tidak cukup untuk hasil + cadangan. */
object StorageGuard {
    const val RESERVE_BYTES = 32L * 1024 * 1024

    fun needed(inputBytes: Long) = inputBytes + inputBytes / 5 + RESERVE_BYTES

    fun check(dir: File, neededBytes: Long) {
        dir.mkdirs()
        val free = dir.usableSpace
        if (free < neededBytes) throw EngineFailure("Ruang kurang: butuh ${neededBytes / 1_048_576} MB, tersedia ${free / 1_048_576} MB")
    }
}

class EngineContext(
    val context: Context,
    val inputs: List<ProbeResult>,
    val names: List<String>,
    val preset: ConversionPreset,
    val stripMetadata: Boolean,
    val part: File,
    val control: JobControl,
    val clipInMs: Long? = null,
    val clipOutMs: Long? = null,
    val log: (String) -> Unit,
)

interface ConversionEngine {
    val tier: ExecutionTier

    /** Tulis hasil ke [EngineContext.part]. Lempar [EngineFailure]/[CancelledByUser]. */
    fun run(ctx: EngineContext)
}

/** Stub aman: modul FFmpeg opsional belum terpasang. Ganti dengan implementasi nyata dari paket. */
class FfmpegEngineStub : ConversionEngine {
    override val tier = ExecutionTier.FFMPEG
    override fun run(ctx: EngineContext) = throw EngineFailure("Modul FFmpeg belum terpasang", retryable = false)
}

