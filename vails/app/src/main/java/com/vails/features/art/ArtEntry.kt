package com.vails.features.art

import android.content.Context
import com.vails.contract.ModuleEntry
import com.vails.contract.ModuleId
import com.vails.contract.ModulePayload
import com.vails.contract.ModuleResult
import com.vails.contract.ModuleStatus

/** Placeholder. Dimuat ModuleRouter lewat nama kelas (konstruktor tanpa argumen). */
class ArtEntry : ModuleEntry {
    override val moduleId: ModuleId = ModuleId.ART
    override val status: ModuleStatus = ModuleStatus.PLACEHOLDER

    override fun execute(context: Context, payload: ModulePayload): ModuleResult =
        ModuleResult.Success(
            "Art (placeholder) — aksi '${payload.action}', ${payload.inputUris.size} berkas"
        )
}
