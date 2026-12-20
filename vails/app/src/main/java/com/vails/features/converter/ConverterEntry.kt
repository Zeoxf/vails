package com.vails.features.converter

import android.content.Context
import com.vails.contract.ModuleActions
import com.vails.contract.ModuleEntry
import com.vails.contract.ModuleId
import com.vails.contract.ModulePayload
import com.vails.contract.ModuleResult
import com.vails.contract.ModuleStatus

/** Placeholder. Dimuat ModuleRouter lewat nama kelas (konstruktor tanpa argumen). */
class ConverterEntry : ModuleEntry {
    override val moduleId: ModuleId = ModuleId.CONVERTER
    override val status: ModuleStatus = ModuleStatus.PLACEHOLDER
    override val capabilities: Set<String> = setOf(ModuleActions.OPEN, ModuleActions.CONVERT)

    override fun execute(context: Context, payload: ModulePayload): ModuleResult =
        ModuleResult.Success(
            "Converter (placeholder) — aksi '${payload.action}', ${payload.inputUris.size} berkas"
        )
}
