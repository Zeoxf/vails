package com.vails.features.converter.probe

import com.vails.contract.ConverterCapability
import com.vails.contract.MediaGroup

/** Tindak lanjut yang ditawarkan UI untuk satu rencana. */
enum class PlanAction { NONE, INSTALL_MODULE, IMPORT_PACKAGE, HANDOFF_BRIDGE }

enum class ExecutionTier { NATIVE, FFMPEG, BRIDGE, NONE }

data class RoutePlan(
    val tier: ExecutionTier,
    val capability: ConverterCapability,
    val action: PlanAction,
    val reason: String,
)

/** Keadaan lingkungan saat memilih jalur. Diisi dari registry paket dan saklar pengguna. */
data class EngineState(
    val ffmpegInstalled: Boolean = false,
    val bridgeAllowed: Boolean = false,
)

/**
 * Memilih jalur 3 tingkat: Native → FFmpeg → Bridge. Murni (tanpa Android) sehingga mudah diuji.
 * Bridge dipakai hanya bila pengguna mengizinkan.
 */
object CapabilityRouter {
    /** Berat: lebih dari 2 GB atau 2 jam lebih baik diserahkan ke worker eksternal bila diizinkan. */
    const val HEAVY_BYTES = 2L * 1024 * 1024 * 1024
    const val HEAVY_MS = 2L * 60 * 60 * 1000

    private val PHOTO_OUT = setOf("jpg", "jpeg", "png", "webp")
    private val AUDIO_NATIVE_OUT = setOf("m4a", "aac", "wav")
    private val TEXT_OUT = setOf("md", "txt", "json", "csv")
    private val FFMPEG_VIDEO_OUT = setOf("mp4", "webm", "mkv", "mov", "gif", "jpg")
    private val FFMPEG_AUDIO_OUT = setOf("mp3", "aac", "ogg", "opus", "wav", "flac", "m4a")

    fun plan(input: ProbeResult, targetExt: String, engines: EngineState): RoutePlan {
        val target = targetExt.lowercase().removePrefix(".")
        val heavy = input.sizeBytes > HEAVY_BYTES || input.durationMs > HEAVY_MS
        val native = nativeCapable(input, target)
        if (native != null) return native
        val ffmpegOk = ffmpegCapable(input, target)
        if (ffmpegOk) {
            return when {
                engines.ffmpegInstalled && !(heavy && engines.bridgeAllowed) ->
                    RoutePlan(ExecutionTier.FFMPEG, ConverterCapability.FFMPEG_READY, PlanAction.NONE, "Diproses FFmpeg lokal")
                engines.bridgeAllowed ->
                    RoutePlan(ExecutionTier.BRIDGE, ConverterCapability.BRIDGE_ONLY, PlanAction.HANDOFF_BRIDGE,
                        if (heavy) "Berkas besar, diserahkan ke worker eksternal" else "Modul FFmpeg belum terpasang; pakai Bridge")
                else -> RoutePlan(ExecutionTier.NONE, ConverterCapability.NEEDS_MODULE, PlanAction.INSTALL_MODULE,
                    "Perlu modul FFmpeg: pasang, impor paket, atau izinkan Bridge")
            }
        }
        // Format/codec di luar daftar FFmpeg Vails: hanya jalur luar.
        return if (engines.bridgeAllowed)
            RoutePlan(ExecutionTier.BRIDGE, ConverterCapability.BRIDGE_ONLY, PlanAction.HANDOFF_BRIDGE, "Codec/format langka: diteruskan ke worker eksternal")
        else RoutePlan(ExecutionTier.NONE, ConverterCapability.NEEDS_MODULE, PlanAction.IMPORT_PACKAGE,
            "Format ${input.ext.ifEmpty { input.mime }} → $target belum didukung; impor paket atau izinkan Bridge")
    }

    private fun nativeCapable(i: ProbeResult, target: String): RoutePlan? {
        val ok = when (i.group) {
            MediaGroup.PHOTO -> target in PHOTO_OUT
            MediaGroup.AUDIO -> target in AUDIO_NATIVE_OUT && i.nativeReadable && i.audioCodec != null
            MediaGroup.TEXT -> target in TEXT_OUT
            // Ekstrak audio dari video juga bisa bawaan bila trek audionya terbaca.
            MediaGroup.VIDEO -> target in AUDIO_NATIVE_OUT && i.nativeReadable && i.audioCodec != null
            MediaGroup.ARCHIVE, MediaGroup.UNKNOWN -> false
        } || (target == "zip") // ZIP sebagai bundel: berlaku untuk semua jenis masukan
        return if (ok) RoutePlan(ExecutionTier.NATIVE, ConverterCapability.NATIVE_READY, PlanAction.NONE, "Diproses bawaan Android") else null
    }

    private fun ffmpegCapable(i: ProbeResult, target: String): Boolean = when (i.group) {
        MediaGroup.VIDEO -> target in FFMPEG_VIDEO_OUT || target in FFMPEG_AUDIO_OUT // ekstrak audio
        MediaGroup.AUDIO -> target in FFMPEG_AUDIO_OUT
        else -> false
    }

    /** Badge per format tujuan untuk satu masukan (dipakai header UI). */
    fun badgesFor(input: ProbeResult, targets: List<String>, engines: EngineState): Map<String, ConverterCapability> =
        targets.associateWith { plan(input, it, engines).capability }
}
