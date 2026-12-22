package com.vails.features.converter.exec

import android.content.Context
import android.util.Log
import com.arthenica.ffmpegkit.FFmpegKit
import com.vails.contract.EngineState
import com.vails.contract.EngineStore
import com.vails.contract.Redactor
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Memuat .so dari folder aplikasi lalu menjalankan FFmpegKit (classes.jar ada di APK). */
object FfmpegRuntime {
    private var loaded = false
    @Volatile var loadError: String? = null
        private set

    fun usable(context: Context) = loadError == null && EngineStore.state(context) == EngineState.INSTALLED

    /** Dipanggil setelah pasang ulang agar percobaan muat diulang. */
    fun reset() { loadError = null }

    @Synchronized private fun load(context: Context) {
        if (loaded) return
        try {
            // Membuat FFmpegKit melewati System.loadLibrary, yang tidak bisa melihat folder aplikasi.
            System.setProperty("enable.ffmpeg.kit.test.mode", "true")
            var pending = EngineStore.libs(context)
            if (pending.isEmpty()) throw UnsatisfiedLinkError("Pustaka tidak ditemukan")
            // Urutan dependensi tidak diasumsikan: ulangi yang gagal selama masih ada kemajuan.
            while (pending.isNotEmpty()) {
                var last: UnsatisfiedLinkError? = null
                val failed = pending.filter { so ->
                    try { System.load(so.absolutePath); false } catch (e: UnsatisfiedLinkError) { last = e; true }
                }
                if (failed.size == pending.size) throw last!!
                pending = failed
            }
            // Mode di atas juga melewati pengalihan log/progres, jadi dinyalakan manual.
            com.arthenica.ffmpegkit.FFmpegKitConfig.enableRedirection()
            loaded = true
        } catch (e: Throwable) {
            if (e !is LinkageError && e !is SecurityException) throw e
            loadError = "Sistem menolak memuat mesin"
            Log.w("VailsFfmpeg", Redactor.text(e.message ?: e.javaClass.simpleName))
            throw EngineFailure("Mesin FFmpeg gagal dimuat; pakai Termux atau pasang ulang")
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
                loadError = "Pustaka tidak cocok"
                throw EngineFailure("Mesin FFmpeg tidak cocok dengan aplikasi")
            }
        }
    }
}
