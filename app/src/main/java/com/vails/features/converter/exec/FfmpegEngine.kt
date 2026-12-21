package com.vails.features.converter.exec

import com.vails.features.converter.module.FfmpegCommands
import com.vails.features.converter.probe.ExecutionTier
import java.io.File

/** Pelaksana argumen FFmpeg yang disediakan paket modul (JNI/exec). Dimuat dari paket, bukan dari APK ini. */
interface FfmpegBackend {
    /** Jalankan [args]; kembalikan exit code. [onLine] menerima baris progres/log. */
    fun run(args: List<String>, control: JobControl, onLine: (String) -> Unit): Int
}

/** Titik pemuatan backend dari paket. Belum ada pemuat: paket baru terpasang & terverifikasi, belum dieksekusi. */
object FfmpegBackendLoader {
    fun load(context: android.content.Context): FfmpegBackend? = BundledFfmpeg.backend()
}

class FfmpegEngine(private val backendProvider: (android.content.Context) -> FfmpegBackend? = FfmpegBackendLoader::load) : ConversionEngine {
    override val tier = ExecutionTier.FFMPEG

    override fun run(ctx: EngineContext) {
        val backend = backendProvider(ctx.context)
            ?: throw EngineFailure("FFmpeg tidak ikut dalam APK ini (taruh AAR di app/libs lalu build ulang)")

        val input = ctx.inputs.first()
        val staged = File(ctx.context.cacheDir, "ffmpeg-in-${System.nanoTime()}.${input.ext.ifEmpty { "bin" }}")
        try {
            (ctx.context.contentResolver.openInputStream(input.uri) ?: throw EngineFailure("Berkas tidak bisa dibuka", true)).use { i ->
                staged.outputStream().use { o -> i.copyTo(o) }
            }
            ctx.control.checkpoint()
            val args = try {
                FfmpegCommands.build(ctx.preset, staged.path, ctx.part.path, ctx.clipInMs, ctx.clipOutMs, ctx.stripMetadata)
            } catch (e: IllegalArgumentException) { throw EngineFailure(e.message ?: "Format tidak dikenal") }
            val code = backend.run(args, ctx.control) { ctx.log(it) }
            ctx.control.checkpoint()
            if (code != 0) throw EngineFailure("FFmpeg keluar dengan kode $code")
        } finally { staged.delete() }
    }
}
