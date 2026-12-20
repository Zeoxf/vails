package com.vails.features.editor

import android.content.Context
import com.vails.contract.ModuleActions
import com.vails.contract.ModuleEntry
import com.vails.contract.ModuleId
import com.vails.contract.ModulePayload
import com.vails.contract.ModuleResult
import com.vails.contract.ModuleStatus

/** Placeholder. Dimuat ModuleRouter lewat nama kelas (konstruktor tanpa argumen). */
class EditorEntry : ModuleEntry {
    override val moduleId: ModuleId = ModuleId.EDITOR
    override val status: ModuleStatus = ModuleStatus.PLACEHOLDER
    override val capabilities: Set<String> = setOf(ModuleActions.OPEN, ModuleActions.EDIT)

    override fun execute(context: Context, payload: ModulePayload): ModuleResult =
        ModuleResult.Success(
            "Editor (placeholder) — aksi '${payload.action}', ${payload.inputUris.size} berkas"
        )
}
