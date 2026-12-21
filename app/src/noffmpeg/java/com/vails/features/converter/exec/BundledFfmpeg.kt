package com.vails.features.converter.exec

/** Dipakai bila app/libs tidak berisi AAR: FFmpeg tidak ikut dalam APK. */
object BundledFfmpeg {
    const val available = false
    fun backend(): FfmpegBackend? = null
}
