package com.vails.core.downloader

import android.app.Activity
import android.content.Context
import android.content.Intent
import com.vails.contract.ModuleEntry
import com.vails.contract.ModuleId
import com.vails.contract.ModulePayload
import com.vails.contract.ModuleResult
import com.vails.contract.ModuleStatus
import com.vails.core.downloader.ui.DownloaderScreen

class DownloaderEntry : ModuleEntry {
    override val moduleId: ModuleId = ModuleId.DOWNLOADER
    override val status: ModuleStatus = ModuleStatus.AVAILABLE

    override fun execute(context: Context, payload: ModulePayload): ModuleResult {
        val intent = Intent(context, DownloaderScreen::class.java)
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return ModuleResult.Launched
    }
}
