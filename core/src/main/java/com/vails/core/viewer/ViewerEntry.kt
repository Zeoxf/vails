package com.vails.core.viewer

import android.app.Activity
import com.vails.core.album.AlbumScreen
import android.content.Context
import android.content.Intent
import com.vails.contract.ModuleActions
import com.vails.contract.ModuleEntry
import com.vails.contract.ModuleId
import com.vails.contract.ModuleParams
import com.vails.contract.ModulePayload
import com.vails.contract.ModuleResult
import com.vails.contract.ModuleStatus
import com.vails.core.notes.ui.NotesScreen

class ViewerEntry : ModuleEntry {
    override val moduleId: ModuleId = ModuleId.VIEWER
    override val status: ModuleStatus = ModuleStatus.AVAILABLE

    override val capabilities: Set<String> =
        setOf(ModuleActions.OPEN, ModuleActions.OPEN_ASSET, ModuleActions.CAPTURE_FRAME, ModuleActions.OPEN_NOTES)

    override fun execute(context: Context, payload: ModulePayload): ModuleResult {
        when (payload.action) {
            ModuleActions.CAPTURE_FRAME -> return ViewerHost.requestCapture(
                payload.params[ModuleParams.ASSET_ID],
                payload.params[ModuleParams.POSITION_MS]?.toLongOrNull() ?: 0L,
            )
            ModuleActions.OPEN_NOTES -> {
                val intent = NotesScreen.intentFor(
                    context,
                    assetId = payload.params[ModuleParams.ASSET_ID],
                    sourceUrl = payload.params[ModuleParams.SOURCE_URL],
                )
                context.startActivity(intent)
                return ModuleResult.Launched
            }
        }

        // Ada berkas/aset -> ViewerHost (pemutar). Tanpa berkas -> daftar media lokal (AlbumScreen).
        val uri = payload.inputUris.firstOrNull()
        val intent = if (uri != null) Intent(context, ViewerHost::class.java) else Intent(context, AlbumScreen::class.java)
        if (uri != null) {
            intent.data = uri
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            payload.params[ModuleParams.ASSET_ID]?.let { intent.putExtra(EXTRA_ASSET_ID, it) }
            payload.params[ModuleParams.POSITION_MS]?.toLongOrNull()?.let { intent.putExtra(EXTRA_POSITION_MS, it) }
        }
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val shared = if (uri != null) StageTransition.options(payload.params[ModuleParams.ASSET_ID]) else null
        context.startActivity(intent, shared)
        @Suppress("DEPRECATION")
        if (shared == null) (context as? Activity)?.overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        return ModuleResult.Launched
    }

    companion object {
        const val EXTRA_ASSET_ID = "com.vails.extra.ASSET_ID"
        const val EXTRA_POSITION_MS = "com.vails.extra.POSITION_MS"
    }
}
