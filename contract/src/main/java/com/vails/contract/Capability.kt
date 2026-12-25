package com.vails.contract

/** Badge kapabilitas lintas modul yang ditampilkan di UI. */
enum class CapabilityBadge(val label: String) {
    READY("Siap"),
    UPDATE_AVAILABLE("Pembaruan tersedia"),
    BRIDGE_ONLY("Hanya via Bridge"),
    NOT_INSTALLED("Belum terpasang"),
}

/** Hasil handshake satu modul: badge + aksi yang bisa dipanggil lewat [ModuleRouter]. */
data class ModuleCapability(
    val module: ModuleId,
    val badge: CapabilityBadge,
    val actions: Set<String>,
    val detail: String = "",
)

/**
 * Masukan handshake dari luar contract (core yang mengisi).
 *  - [installedVersions]/[availableVersions]: versionCode per [ModuleId.id] (mis. dari registry paket & manifest rilis).
 *  - [bridgeEnabled]: saklar Termux Bridge manual (default MATI).
 *  - [bridgeCapableModules]: modul yang bisa bekerja lewat Bridge walau belum terpasang.
 */
data class CapabilityContext(
    val installedVersions: Map<String, Long> = emptyMap(),
    val availableVersions: Map<String, Long> = emptyMap(),
    val bridgeEnabled: Boolean = false,
    val bridgeCapableModules: Set<ModuleId> = emptySet(),
)

object CapabilityHandshake {

    fun badgeFor(module: ModuleId, status: ModuleStatus, ctx: CapabilityContext): CapabilityBadge {
        val viaBridge = ctx.bridgeEnabled && module in ctx.bridgeCapableModules
        return when (status) {
            ModuleStatus.AVAILABLE -> {
                val have = ctx.installedVersions[module.id]
                val latest = ctx.availableVersions[module.id]
                if (have != null && latest != null && latest > have) CapabilityBadge.UPDATE_AVAILABLE
                else CapabilityBadge.READY
            }
            // Placeholder belum bisa mengerjakan apa pun sendiri: hanya Bridge yang bisa menggantikan.
            ModuleStatus.PLACEHOLDER, ModuleStatus.NOT_INSTALLED ->
                if (viaBridge) CapabilityBadge.BRIDGE_ONLY else CapabilityBadge.NOT_INSTALLED
        }
    }

    fun detailFor(status: ModuleStatus, badge: CapabilityBadge): String = when {
        badge == CapabilityBadge.BRIDGE_ONLY -> "Berjalan hanya jika Termux Bridge menyala"
        status == ModuleStatus.PLACEHOLDER -> "Placeholder: modul belum diimplementasikan"
        badge == CapabilityBadge.UPDATE_AVAILABLE -> "Versi lebih baru tersedia"
        badge == CapabilityBadge.NOT_INSTALLED -> "Pasang paketnya lewat Package Manager"
        else -> ""
    }

    fun build(router: ModuleRouter, ctx: CapabilityContext = CapabilityContext()): List<ModuleCapability> =
        ModuleId.values().map { m ->
            val status = router.statusOf(m)
            val badge = badgeFor(m, status, ctx)
            val actions = if (badge == CapabilityBadge.READY || badge == CapabilityBadge.UPDATE_AVAILABLE) {
                router.actionsOf(m)
            } else emptySet()
            ModuleCapability(m, badge, actions, detailFor(status, badge))
        }
}
