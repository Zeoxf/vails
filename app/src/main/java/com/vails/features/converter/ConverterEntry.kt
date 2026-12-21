package com.vails.features.converter

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.vails.contract.ModuleActions
import com.vails.contract.ModuleEntry
import com.vails.contract.ModuleId
import com.vails.contract.ModulePayload
import com.vails.contract.ModuleResult
import com.vails.contract.ModuleStatus
import com.vails.features.converter.ui.ConverterActivity

/** Dimuat ModuleRouter lewat nama kelas (konstruktor tanpa argumen). */
class ConverterEntry : ModuleEntry {
    override val moduleId: ModuleId = ModuleId.CONVERTER
    override val status: ModuleStatus = ModuleStatus.AVAILABLE
    override val capabilities: Set<String> = setOf(ModuleActions.OPEN, ModuleActions.CONVERT)

    override fun execute(context: Context, payload: ModulePayload): ModuleResult {
        val intent = Intent(context, ConverterActivity::class.java)
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (payload.inputUris.isNotEmpty()) {
            intent.clipData = ClipData.newRawUri("converter", payload.inputUris.first()).also { clip ->
                payload.inputUris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
            }
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        intent.putExtra("params", Bundle().also { b -> payload.params.forEach { (k, v) -> b.putString(k, v) } })
        context.startActivity(intent)
        return ModuleResult.Launched
    }
}
