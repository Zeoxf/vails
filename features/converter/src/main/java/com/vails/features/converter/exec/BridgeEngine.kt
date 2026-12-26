package com.vails.features.converter.exec

import android.content.Context
import com.vails.features.converter.probe.ExecutionTier
import com.vails.contract.BridgeJob
import com.vails.contract.BridgeJobType
import com.vails.contract.BridgeState
import com.vails.contract.ConverterHostRegistry
import com.vails.contract.StatusResult
import com.vails.contract.SubmitResult
import com.vails.contract.TermuxBridge
import com.vails.contract.TermuxBridgeFactory
import java.io.File

/** Menyerahkan job ke worker Termux (tools/termux/vails_convert_worker.py). */
class BridgeEngine : ConversionEngine {
    override val tier = ExecutionTier.BRIDGE

    override fun run(ctx: EngineContext) {
        val bridge = bridge(ctx.context)
        val input = ctx.inputs.first()
        val inName = "input." + input.ext.filter { it.isLetterOrDigit() }.ifEmpty { "bin" }
        val outName = "output." + ctx.preset.targetExt.lowercase()
        val id = bridge.newJobId()
        try {
            val source = ctx.context.contentResolver.openInputStream(input.uri) ?: throw EngineFailure("Berkas tidak bisa dibuka")
            source.use { check(bridge.stageInput(id, inName, it, maxBytes = 8L * 1024 * 1024 * 1024)) }
            val p = ctx.preset.params
            val params = buildMap {
                listOf("maxHeight" to "max_height", "videoKbps" to "video_kbps", "bitrateKbps" to "audio_kbps", "fps" to "fps")
                    .forEach { (from, to) -> p[from]?.let { put(to, it) } }
                ctx.clipInMs?.let { put("clip_in_ms", it.toString()) }
                ctx.clipOutMs?.let { put("clip_out_ms", it.toString()) }
                put("strip", if (ctx.stripMetadata) "1" else "0")
            }
            check(bridge.submit(BridgeJob(id, BridgeJobType.CONVERT_MEDIA, inName, outName, params)))
            ctx.log("Job dikirim ke Termux")
            val start = System.currentTimeMillis()
            var seen = start
            var last = ""
            while (true) {
                ctx.control.checkpoint()
                when (val r = bridge.readStatus(id)) {
                    is StatusResult.Found -> {
                        val s = r.status
                        val line = "Termux ${s.state.wire} ${s.progress}% ${s.message}"
                        if (line != last) { last = line; seen = System.currentTimeMillis(); ctx.log(line) }
                        if (s.state == BridgeState.ERROR) throw EngineFailure("Worker: ${s.message}")
                        if (s.state == BridgeState.DONE) {
                            val out = s.outputFile ?: throw EngineFailure("Hasil worker tidak ditemukan")
                            out.copyTo(ctx.part, overwrite = true)
                            return
                        }
                    }
                    is StatusResult.Pending -> if (System.currentTimeMillis() - start > 120_000) throw EngineFailure("Worker Termux tidak merespons")
                    is StatusResult.Unavailable -> throw EngineFailure(r.reason)
                    // status.json bisa sedang ditulis; batas diam di bawah yang memutuskan.
                    is StatusResult.Invalid -> Unit
                }
                if (System.currentTimeMillis() - seen > 30 * 60_000L) throw EngineFailure("Worker diam terlalu lama")
                Thread.sleep(1000)
            }
        } finally { bridge.cleanup(id) }
    }

    private fun check(r: SubmitResult) {
        if (r is SubmitResult.Unavailable) throw EngineFailure(r.reason)
        if (r is SubmitResult.Invalid) throw EngineFailure(r.reason)
    }

    companion object {
        fun bridge(context: Context): TermuxBridge =
            TermuxBridgeFactory.create(context, ConverterHostRegistry.host?.bridgeDir(context))
    }
}
