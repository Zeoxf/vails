package com.vails.features.converter

import android.view.ViewGroup
import android.widget.LinearLayout
import com.vails.contract.EmbeddedStage
import com.vails.contract.StageProvider
import com.vails.features.converter.ui.ConverterStage
import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import android.os.Bundle
import com.vails.contract.ModuleActions
import com.vails.contract.ModuleEntry
import com.vails.contract.ModuleId
import com.vails.contract.ModuleParams
import com.vails.contract.ModulePayload
import com.vails.contract.ModuleResult
import com.vails.contract.ModuleStatus
import com.vails.features.converter.ui.ConverterActivity
import java.io.File

/** Dimuat ModuleRouter lewat nama kelas (konstruktor tanpa argumen). */
class ConverterEntry : ModuleEntry, StageProvider {
    override fun createStage(activity: Activity, container: ViewGroup): EmbeddedStage {
        val content = LinearLayout(activity)
        container.addView(content, ViewGroup.LayoutParams(-1, -1))
        return ConverterStage(activity, content)
    }

    internal companion object {
        /** Validasi preset paket; tanpa Context agar bisa diuji di JVM. */
        fun importPreset(payload: ModulePayload): ModuleResult {
            val dir = payload.params[ModuleParams.PACK_DIR] ?: return ModuleResult.Failure("packDir kosong")
            return try {
                ModuleResult.Success("${PresetPacks.parse(File(dir), "check").size} preset")
            } catch (e: Exception) {
                ModuleResult.Failure("presets.json tidak valid: ${e.message}")
            }
        }
    }

    override val moduleId: ModuleId = ModuleId.CONVERTER
    override val status: ModuleStatus = ModuleStatus.AVAILABLE
    override val capabilities: Set<String> = setOf(ModuleActions.OPEN, ModuleActions.CONVERT, ModuleActions.IMPORT_PRESET)

    override fun execute(context: Context, payload: ModulePayload): ModuleResult {
        if (payload.action == ModuleActions.IMPORT_PRESET) return importPreset(payload)
        if (payload.action == ModuleActions.EDITOR_RENDER) return try {
            val json = org.json.JSONArray(payload.params.getValue("args"))
            val backend = com.vails.features.converter.exec.FfmpegRuntime.backend(context)
            val code = backend?.run(List(json.length()) { json.getString(it) }, com.vails.features.converter.exec.JobControl()) { line ->
                line.removePrefix("FFmpeg ").removeSuffix(" dtk").toLongOrNull()?.let { com.vails.contract.ExportProgress.seconds = it }
            }
            when (code) {
                0 -> ModuleResult.Success("ok")
                null -> ModuleResult.Failure("Mesin FFmpeg belum terpasang")
                else -> ModuleResult.Failure("FFmpeg gagal (kode $code)")
            }
        } catch (e: Exception) {
            ModuleResult.Failure(e.message ?: "FFmpeg gagal", e)
        }
        val intent = Intent(context, ConverterActivity::class.java)
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (payload.inputUris.isNotEmpty()) {
            intent.clipData = ClipData.newRawUri("converter", payload.inputUris.first()).also { clip ->
                payload.inputUris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
            }
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        intent.putExtra("params", Bundle().also { b -> payload.params.forEach { (k, v) -> b.putString(k, v) } })
        // Intent eksplisit tidak divalidasi resolveActivity(), jadi tanya PackageManager langsung.
        try {
            @Suppress("DEPRECATION")
            context.packageManager.getActivityInfo(intent.component!!, 0)
        } catch (e: PackageManager.NameNotFoundException) {
            Log.w("VailsConverter", "ConverterActivity tidak terdaftar di manifest")
            return ModuleResult.Failure("Layar Converter belum terdaftar di APK ini; perbarui aplikasi")
        }
        context.startActivity(intent)
        return ModuleResult.Launched
    }
}
