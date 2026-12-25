package com.vails.features.editor

import com.vails.contract.EditorInbox
import android.content.Context
import com.vails.contract.ModuleActions
import com.vails.contract.ModuleEntry
import com.vails.contract.ModuleId
import com.vails.contract.ModulePayload
import com.vails.contract.ModuleResult
import com.vails.contract.ModuleStatus

/** Dimuat ModuleRouter lewat nama kelas (konstruktor tanpa argumen). */
class EditorEntry : ModuleEntry, com.vails.contract.StageProvider {
    override fun createStage(activity: android.app.Activity, container: android.view.ViewGroup) =
        EditorStage(activity, container)

    override val moduleId: ModuleId = ModuleId.EDITOR
    override val status: ModuleStatus = ModuleStatus.AVAILABLE
    override val capabilities: Set<String> = setOf(ModuleActions.OPEN, ModuleActions.EDIT)

    override fun execute(context: Context, payload: ModulePayload): ModuleResult {
        return try {
            // Dibuka dari menu (tanpa berkas/tier) = beranda project; handoff tetap langsung ke editor.
            if (payload.action == ModuleActions.OPEN && payload.inputUris.isEmpty() && payload.params.isEmpty()) {
                val home = android.content.Intent(context, com.vails.features.editor.home.EditorHomeActivity::class.java)
                if (context !is android.app.Activity) home.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(home)
                return ModuleResult.Launched
            }
            EditorInbox.uri = payload.inputUris.firstOrNull()?.toString()
            EditorInbox.tiers = payload.params[com.vails.contract.EditorCapabilities.PARAM_TIERS]
            EditorInbox.tier = payload.params[com.vails.contract.EditorCapabilities.PARAM_TIER]
            val i = android.content.Intent()
                .setClassName(context.packageName, "com.vails.core.MainActivity")
                .putExtra(EditorInbox.EXTRA_SHOW, moduleId.id)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (context !is android.app.Activity) i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(i)
            ModuleResult.Launched
        } catch (e: android.content.ActivityNotFoundException) {
            ModuleResult.Failure("Beranda tidak ditemukan", e)
        }
    }
}
