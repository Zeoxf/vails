package com.vails.core.viewer

import android.app.Activity
import android.content.Context
import android.content.Intent
import com.vails.contract.ModuleEntry
import com.vails.contract.ModuleId
import com.vails.contract.ModulePayload
import com.vails.contract.ModuleResult
import com.vails.contract.ModuleStatus

class ViewerEntry : ModuleEntry {
    override val moduleId: ModuleId = ModuleId.VIEWER
    override val status: ModuleStatus = ModuleStatus.AVAILABLE

    override fun execute(context: Context, payload: ModulePayload): ModuleResult {
        val intent = Intent(context, ViewerScreen::class.java)
        // Hasil dari modul lain (mis. Downloader) dikirim sebagai content:// URI lewat ModuleRouter.
        payload.inputUris.firstOrNull()?.let { uri ->
            intent.data = uri
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return ModuleResult.Launched
    }
}
