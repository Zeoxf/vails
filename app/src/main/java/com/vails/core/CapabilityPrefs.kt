package com.vails.core

import android.content.Context
import com.vails.contract.CapabilityBadge
import com.vails.contract.CapabilityContext
import com.vails.contract.EngineAvailability
import com.vails.contract.EngineStatus
import com.vails.contract.EngineStore
import com.vails.contract.JsonInstalledRegistry
import com.vails.contract.ModuleId
import java.io.File

/**
 * Pengisi [CapabilityContext] dari sisi core (1.1.8). Kunci `bridge_enabled` di SharedPreferences "vails"
 * adalah saklar Manual Bridge 1.1.7 (default MATI); saat merge, `Settings.bridgeEnabled` cukup memakai kunci yang sama.
 */
object CapabilityPrefs {
    const val KEY_BRIDGE_ENABLED = "bridge_enabled"

    fun bridgeEnabled(context: Context): Boolean =
        context.getSharedPreferences("vails", Context.MODE_PRIVATE).getBoolean(KEY_BRIDGE_ENABLED, false)

    fun context(context: Context): CapabilityContext {
        val registry = JsonInstalledRegistry(File(context.filesDir, "installed_packages.json"))
        val installed = HashMap<String, Long>()
        ModuleId.values().forEach { m -> registry.get(m.id)?.let { installed[m.id] = it } }
        // Mesin hanya dihitung terpasang bila berkasnya nyata dan bisa dipakai.
        val engine = EngineAvailability.check(context).status
        if (engine == EngineStatus.INSTALLED || engine == EngineStatus.READY) installed[EngineStore.ID] = EngineStore.VERSION_CODE
        return CapabilityContext(
            installedVersions = installed,
            bridgeEnabled = bridgeEnabled(context),
            bridgeCapableModules = setOf(ModuleId.CONVERTER),
        )
    }

    /** Warna badge dari token tema: Siap=ok, Pembaruan=accent, Hanya Bridge=warn, Belum terpasang=bad. */
    fun colorOf(badge: CapabilityBadge, c: com.vails.contract.ThemeColors): Int = when (badge) {
        CapabilityBadge.READY -> c.ok
        CapabilityBadge.UPDATE_AVAILABLE -> c.accent
        CapabilityBadge.BRIDGE_ONLY -> c.warn
        CapabilityBadge.NOT_INSTALLED -> c.bad
    }
}
