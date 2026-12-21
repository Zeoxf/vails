package com.vails.features.converter.exec

import android.os.Build
import com.arthenica.ffmpegkit.FFmpegKit
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Dipakai bila app/libs berisi AAR FFmpegKit (hanya 64-bit). */
object BundledFfmpeg {
    val available: Boolean = Build.SUPPORTED_64_BIT_ABIS.isNotEmpty()

    fun backend(): FfmpegBackend? = if (!available) null else object : FfmpegBackend {
        override fun run(args: List<String>, control: JobControl, onLine: (String) -> Unit): Int {
            // Opsi progress ke stdout tidak berguna di dalam proses app.
            val clean = args.filter { it != "-progress" && it != "pipe:1" && it != "-nostats" }
            while (true) {
            control.checkpoint()
            val done = CountDownLatch(1)
            var paused = false
            var last = 0L
            try {
                val session = FFmpegKit.executeWithArgumentsAsync(clean.toTypedArray(), { done.countDown() }, null, { s ->
                    val now = System.currentTimeMillis()
                    if (now - last > 1000) { last = now; onLine("FFmpeg ${s.time.toLong() / 1000} dtk") }
                })
                // FFmpeg tidak bisa dibekukan: Jeda menghentikan sesi, Lanjut mengulang dari awal.
                while (!done.await(200, TimeUnit.MILLISECONDS)) {
                    paused = control.isPaused
                    if (control.cancelled || paused) { FFmpegKit.cancel(session.sessionId); done.await(5, TimeUnit.SECONDS); break }
                }
                if (paused && !control.cancelled) { onLine("Dijeda; Lanjut mengulang dari awal"); continue }
                return session.returnCode?.value ?: -1
            } catch (e: LinkageError) {
                throw EngineFailure("Pustaka FFmpeg gagal dimuat")
            }
            }
        }
    }
}
