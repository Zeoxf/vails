package com.vails.features.converter

import android.app.Activity
import android.content.Context
import android.content.Intent
import com.vails.contract.FeatureHandler
import com.vails.contract.ModuleCatalog
import com.vails.contract.ModuleDescriptor
import com.vails.contract.ModuleIntents
import com.vails.contract.ModuleRequest
import com.vails.contract.ModuleResult

/** Dimuat oleh core lewat nama kelas (tanpa import langsung). Wajib punya konstruktor tanpa argumen. */
class ConverterHandler : FeatureHandler {
    override val descriptor: ModuleDescriptor = ModuleCatalog.CONVERTER

    override fun handle(context: Context, request: ModuleRequest): ModuleResult {
        val intent = Intent(context, ConverterActivity::class.java)
        ModuleIntents.fill(intent, request)
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return ModuleResult.Launched
    }
}
