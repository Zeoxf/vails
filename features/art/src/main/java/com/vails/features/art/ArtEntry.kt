package com.vails.features.art

import android.app.Activity
import android.content.Context
import android.content.Intent
import com.vails.contract.ModuleEntry
import com.vails.contract.ModuleId
import com.vails.contract.ModulePayload
import com.vails.contract.ModuleResult
import com.vails.contract.ModuleStatus

/** Dimuat ModuleRouter lewat nama kelas. params "w"/"h" = kanvas baru; inputUris = anotasi; kosong = lanjutkan. */
class ArtEntry : ModuleEntry {
    override val moduleId: ModuleId = ModuleId.ART
    override val status: ModuleStatus = ModuleStatus.AVAILABLE

    override fun execute(context: Context, payload: ModulePayload): ModuleResult {
        val intent = Intent(context, ArtActivity::class.java)
        payload.inputUris.firstOrNull()?.let { intent.setDataAndType(it, "image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        listOf("w", "h").forEach { k -> payload.params[k]?.toIntOrNull()?.let { intent.putExtra(k, it) } }
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return ModuleResult.Launched
    }
}
