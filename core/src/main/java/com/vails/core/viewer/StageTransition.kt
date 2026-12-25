package com.vails.core.viewer

import android.graphics.Bitmap
import android.os.Bundle

/** Titipan sekali pakai dari Album ke Stage untuk transisi elemen bersama. */
object StageTransition {
    class Pending(val assetId: String, val preview: Bitmap, var options: Bundle?)

    private var pending: Pending? = null

    fun name(assetId: String) = "vails_stage_$assetId"
    fun offer(value: Pending?) { pending = value }

    /** Dipakai peluncur; opsi hanya berlaku sekali. */
    fun options(assetId: String?): Bundle? =
        pending?.takeIf { it.assetId == assetId }?.let { p -> p.options.also { p.options = null } }

    /** Dipakai Stage; selalu dikosongkan agar tidak basi. */
    fun take(assetId: String): Bitmap? = pending?.takeIf { it.assetId == assetId }?.preview.also { pending = null }
}
