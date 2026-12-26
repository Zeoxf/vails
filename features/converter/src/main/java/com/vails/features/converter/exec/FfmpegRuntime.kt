package com.vails.features.converter.exec

import android.content.Context
import android.util.Log
import com.arthenica.ffmpegkit.FFmpegKit
import com.vails.contract.EngineAvailability
import com.vails.contract.EngineStatus
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Menjalankan FFmpegKit (classes.jar ada di APK) di atas pustaka yang dimuat [EngineAvailability]. */
object FfmpegRuntime {
    private var configured = false

    fun usable(context: Context): Boolean {
        val s = EngineAvailability.check(context).status
        return s == EngineStatus.READY || s == EngineStatus.INSTALLED
    }

    @Synchronized private fun load(context: Context) {
        val report = EngineAvailability.probe(context)
        if (report.status != EngineStatus.READY) {
            Log.w("VailsFfmpeg", report.detail ?: report.status.name)
            throw EngineFailure("Mesin FFmpeg gagal dimuat (${report.status.label}); pakai Termux atau pasang ulang")
        }
        if (configured) return
        try {
            // Mode test FFmpegKit juga melewati pengalihan log/progres, jadi dinyalakan manual.
            com.arthenica.ffmpegkit.FFmpegKitConfig.enableRedirection()
            configured = true
        } catch (e: LinkageError) {
            EngineAvailability.markBlocked(context, e)
            throw EngineFailure("Mesin FFmpeg tidak cocok dengan aplikasi")
        }
    }

    fun backend(context: Context): FfmpegBackend? = if (!usable(context)) null else object : FfmpegBackend {
        override fun run(args: List<String>, control: JobControl, onLine: (String) -> Unit): Int {
            load(context)
            val clean = args.filter { it != "-progress" && it != "pipe:1" && it != "-nostats" }
            try {
                while (true) {
                    control.checkpoint()
                    val done = CountDownLatch(1)
                    var paused = false
                    var last = 0L
                    val session = FFmpegKit.executeWithArgumentsAsync(clean.toTypedArray(), { done.countDown() }, null, { s ->
                        // Tiap laporan dicatat; teks status tetap dibatasi sekali per detik.
                        com.vails.contract.ExportProgress.millis = s.time.toLong()
                        com.vails.contract.ExportProgress.frames = s.videoFrameNumber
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
                }
            } catch (e: LinkageError) {
                EngineAvailability.markBlocked(context, e)
                throw EngineFailure("Mesin FFmpeg tidak cocok dengan aplikasi")
            }
        }
    }
}
