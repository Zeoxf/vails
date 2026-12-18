package com.vails.core.router

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.vails.contract.FeatureHandler
import com.vails.contract.ModuleCatalog
import com.vails.contract.ModuleDescriptor
import com.vails.contract.ModuleIntents
import com.vails.contract.ModuleRequest
import com.vails.contract.ModuleResult

enum class RouterMode {
    /** Testing lokal: handler dipanggil in-process. */
    MONOLITH,

    /** Rilis: modul = APK terpisah, dipanggil lewat Intent eksplisit. */
    SPLIT;

    companion object {
        fun fromName(name: String?): RouterMode =
            values().firstOrNull { it.name == name } ?: MONOLITH
    }
}

/** Memuat FeatureHandler lewat nama kelas, sehingga core tidak meng-import kelas fitur. */
class MonolithRegistry {
    private val cache = HashMap<String, FeatureHandler>()

    @Synchronized
    fun handlerFor(descriptor: ModuleDescriptor): FeatureHandler? {
        cache[descriptor.id]?.let { return it }
        return try {
            val handler = Class.forName(descriptor.handlerClass)
                .getDeclaredConstructor()
                .newInstance() as? FeatureHandler
            handler?.also { cache[descriptor.id] = it }
        } catch (e: ReflectiveOperationException) {
            null
        }
    }
}

/** Satu-satunya pintu untuk memanggil modul fitur. */
class ModuleRouter(
    private val context: Context,
    var mode: RouterMode = RouterMode.MONOLITH,
    private val registry: MonolithRegistry = MonolithRegistry(),
) {

    fun route(request: ModuleRequest): ModuleResult {
        val descriptor = ModuleCatalog.byId(request.moduleId)
            ?: return ModuleResult.Failure("Modul tidak dikenal: ${request.moduleId}")
        return try {
            when (mode) {
                RouterMode.MONOLITH -> routeMonolith(descriptor, request)
                RouterMode.SPLIT -> routeSplit(descriptor, request)
            }
        } catch (e: ActivityNotFoundException) {
            ModuleResult.Failure("Aktivitas modul tidak ditemukan", e)
        } catch (e: SecurityException) {
            ModuleResult.Failure("Ditolak sistem (keystore/izin tidak cocok?)", e)
        }
    }

    private fun routeMonolith(descriptor: ModuleDescriptor, request: ModuleRequest): ModuleResult {
        val handler = registry.handlerFor(descriptor)
            ?: return ModuleResult.Failure("Handler monolith tidak ditemukan: ${descriptor.handlerClass}")
        return handler.handle(context, request)
    }

    private fun routeSplit(descriptor: ModuleDescriptor, request: ModuleRequest): ModuleResult {
        if (!isInstalled(descriptor.pluginPackage)) return ModuleResult.NotInstalled(descriptor)

        val intent = Intent().setComponent(ComponentName(descriptor.pluginPackage, descriptor.pluginActivity))
        ModuleIntents.fill(intent, request) // termasuk FLAG_GRANT_READ_URI_PERMISSION
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return ModuleResult.Launched
    }

    @Suppress("DEPRECATION")
    private fun isInstalled(packageName: String): Boolean = try {
        context.packageManager.getPackageInfo(packageName, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }
}
