package com.vails.contract

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle

/**
 * Pintu tunggal pemanggilan modul (termasuk Viewer & Downloader).
 *  - MONOLITH (atau modul core): entry dimuat lewat nama kelas & dipanggil in-process.
 *  - SPLIT (modul fitur): cek paket plugin, lalu Intent eksplisit + FLAG_GRANT_READ_URI_PERMISSION.
 */
class ModuleRouter(
    private val context: Context,
    var mode: Mode = Mode.MONOLITH,
) {
    enum class Mode { MONOLITH, SPLIT }

    private val entries = HashMap<ModuleId, ModuleEntry>()

    private fun inProcess(module: ModuleId) = module.isCore || mode == Mode.MONOLITH

    /** Status untuk UI. Pada split, status plugin hanya "terpasang atau tidak". */
    fun statusOf(module: ModuleId): ModuleStatus =
        if (inProcess(module)) {
            loadEntry(module)?.status ?: ModuleStatus.NOT_INSTALLED
        } else {
            if (isInstalled(module.pluginPackage!!)) ModuleStatus.AVAILABLE else ModuleStatus.NOT_INSTALLED
        }

    fun route(module: ModuleId, payload: ModulePayload = ModulePayload()): ModuleResult = try {
        if (inProcess(module)) routeInProcess(module, payload) else routeViaIntent(module, payload)
    } catch (e: ActivityNotFoundException) {
        ModuleResult.Failure("Aktivitas modul tidak ditemukan", e)
    } catch (e: SecurityException) {
        ModuleResult.Failure("Ditolak sistem (izin/signature tidak cocok)", e)
    }

    private fun routeInProcess(module: ModuleId, payload: ModulePayload): ModuleResult {
        val entry = loadEntry(module)
            ?: return ModuleResult.Failure("Entry monolith tidak ditemukan: ${module.entryClass}")
        return entry.execute(context, payload)
    }

    private fun routeViaIntent(module: ModuleId, payload: ModulePayload): ModuleResult {
        val pkg = module.pluginPackage!!
        if (!isInstalled(pkg)) return ModuleResult.NotInstalled(module)

        val intent = Intent().apply {
            component = ComponentName(pkg, module.pluginActivity!!)
            putExtra(EXTRA_MODULE_ID, module.id)
            putExtra(EXTRA_ACTION, payload.action)
            putExtra(EXTRA_PARAMS, Bundle().also { b -> payload.params.forEach { (k, v) -> b.putString(k, v) } })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (payload.inputUris.isNotEmpty()) {
                val clip = ClipData.newRawUri("vails-input", payload.inputUris.first())
                payload.inputUris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
                clipData = clip
            }
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return ModuleResult.Launched
    }

    @Synchronized
    private fun loadEntry(module: ModuleId): ModuleEntry? {
        entries[module]?.let { return it }
        return try {
            (Class.forName(module.entryClass).getDeclaredConstructor().newInstance() as? ModuleEntry)
                ?.also { entries[module] = it }
        } catch (e: ReflectiveOperationException) {
            null
        }
    }

    @Suppress("DEPRECATION")
    private fun isInstalled(packageName: String): Boolean = try {
        context.packageManager.getPackageInfo(packageName, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    companion object {
        const val EXTRA_MODULE_ID = "com.vails.extra.MODULE_ID"
        const val EXTRA_ACTION = "com.vails.extra.ACTION"
        const val EXTRA_PARAMS = "com.vails.extra.PARAMS"
    }
}
