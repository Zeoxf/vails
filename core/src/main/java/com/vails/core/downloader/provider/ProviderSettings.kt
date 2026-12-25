package com.vails.core.downloader.provider

import android.content.Context
import com.vails.core.downloader.UrlRules

enum class ProviderMode { AUTO, MANUAL }

/**
 * Pengaturan provider (tersimpan lokal di perangkat, TIDAK ikut ke zip/rilis).
 * [apiKey] opsional; dikirim sebagai `Authorization: Api-Key <kunci>` hanya ke [apiBaseUrl].
 */
data class ProviderSettings(
    val mode: ProviderMode = ProviderMode.AUTO,
    val manualProviderId: String? = null,
    val apiBaseUrl: String = "",
    val apiKey: String = "",
    val videoQuality: String = "1080",
    val audioOnly: Boolean = false,
    /** Termux Bridge dinyalakan MANUAL oleh pengguna. Default false: HP tanpa Termux tidak pernah menyentuh jalur ini. */
    val bridgeEnabled: Boolean = false,
    /** Endpoint cadangan, satu per baris (lihat [EndpointSpec]). Default berisi API TikTok publik; boleh diubah/dikosongkan. */
    val backupEndpoints: String = EndpointSpec.DEFAULT_LINES,
    /** Folder bridge pilihan (kosong = bawaan aplikasi). Android 11+ perlu folder di penyimpanan bersama + izin Akses semua file. */
    val bridgeDir: String = "",
    /** Registry provider di GitHub Raw (kosong = nonaktif, pakai daftar bawaan). Hanya host GitHub Raw kecuali [registryAllowAnyHost]. */
    val registryUrl: String = "",
    val registryTtlHours: Int = 6,
    val registryAutoSync: Boolean = true,
    val registryAllowAnyHost: Boolean = false,
    /** Carousel/picker: semua item, semua + audio, atau hanya yang pertama. */
    val pickerMode: PickerMode = PickerMode.ALL_MEDIA,
    /** Setelah semua provider gagal PERMANEN dan ada URL media langsung: serahkan ke Android DownloadManager (tanpa verifikasi SHA/ZipGuard). Default MATI. */
    val autoSystemFallback: Boolean = false,
) {
    fun registrySettings() = com.vails.core.downloader.registry.RegistrySettings(
        url = registryUrl.trim(), ttlMs = registryTtlHours.coerceIn(1, 168) * 3_600_000L,
        autoSync = registryAutoSync, allowAnyHost = registryAllowAnyHost,
    )

    /** null = kosong (belum diatur) atau valid; selain itu pesan kesalahan. */
    fun apiBaseUrlError(): String? {
        val u = apiBaseUrl.trim()
        if (u.isEmpty()) return null
        return UrlRules.validate(u)
    }

    val apiConfigured: Boolean get() = apiBaseUrl.isNotBlank() && apiBaseUrlError() == null

    companion object {
        val QUALITIES = listOf("144", "240", "360", "480", "720", "1080", "1440", "2160", "max")
    }
}

interface ProviderSettingsStore {
    fun load(): ProviderSettings
    fun save(settings: ProviderSettings)
}

class MemoryProviderSettingsStore(private var value: ProviderSettings = ProviderSettings()) : ProviderSettingsStore {
    @Synchronized override fun load(): ProviderSettings = value
    @Synchronized override fun save(settings: ProviderSettings) { value = settings }
}

class PrefsProviderSettingsStore(context: Context) : ProviderSettingsStore {
    private val prefs = context.applicationContext.getSharedPreferences("vails_providers", Context.MODE_PRIVATE)

    override fun load(): ProviderSettings = ProviderSettings(
        mode = runCatching { ProviderMode.valueOf(prefs.getString(K_MODE, "") ?: "") }.getOrDefault(ProviderMode.AUTO),
        manualProviderId = prefs.getString(K_MANUAL, null)?.ifEmpty { null },
        apiBaseUrl = prefs.getString(K_BASE, "") ?: "",
        apiKey = prefs.getString(K_KEY, "") ?: "",
        videoQuality = (prefs.getString(K_QUALITY, "1080") ?: "1080").takeIf { it in ProviderSettings.QUALITIES } ?: "1080",
        audioOnly = prefs.getBoolean(K_AUDIO, false),
        bridgeEnabled = prefs.getBoolean(K_BRIDGE, false),
        // Kunci belum pernah disimpan -> pakai default; string kosong yang disimpan pengguna dihormati (= tanpa cadangan).
        backupEndpoints = prefs.getString(K_ENDPOINTS, null)
            ?.takeUnless { it.trim() == EndpointSpec.LEGACY_DEFAULT_LINES }   // daftar bawaan lama → naik ke default baru
            ?: EndpointSpec.DEFAULT_LINES,
        bridgeDir = prefs.getString(K_BRIDGE_DIR, "") ?: "",
        registryUrl = prefs.getString(K_REG_URL, "") ?: "",
        registryTtlHours = prefs.getInt(K_REG_TTL, 6).coerceIn(1, 168),
        registryAutoSync = prefs.getBoolean(K_REG_AUTO, true),
        registryAllowAnyHost = prefs.getBoolean(K_REG_ANY, false),
        pickerMode = PickerMode.fromName(prefs.getString(K_PICKER, null)),
        autoSystemFallback = prefs.getBoolean(K_SYS_FALLBACK, false),
    ).let { s ->
        // Provider lama digantikan api-chain: pilihan manual lama dipetakan agar tidak menjadi "belum dipilih".
        if (s.manualProviderId == "configurable-api" || s.manualProviderId == "backup-endpoints") s.copy(manualProviderId = ApiResolverChain.ID) else s
    }

    override fun save(settings: ProviderSettings) {
        prefs.edit()
            .putString(K_MODE, settings.mode.name)
            .putString(K_MANUAL, settings.manualProviderId ?: "")
            .putString(K_BASE, settings.apiBaseUrl.trim())
            .putString(K_KEY, settings.apiKey.trim())
            .putString(K_QUALITY, settings.videoQuality)
            .putBoolean(K_AUDIO, settings.audioOnly)
            .putBoolean(K_BRIDGE, settings.bridgeEnabled)
            .putString(K_ENDPOINTS, settings.backupEndpoints)
            .putString(K_BRIDGE_DIR, settings.bridgeDir.trim())
            .putString(K_REG_URL, settings.registryUrl.trim())
            .putInt(K_REG_TTL, settings.registryTtlHours.coerceIn(1, 168))
            .putBoolean(K_REG_AUTO, settings.registryAutoSync)
            .putBoolean(K_REG_ANY, settings.registryAllowAnyHost)
            .putString(K_PICKER, settings.pickerMode.name)
            .putBoolean(K_SYS_FALLBACK, settings.autoSystemFallback)
            .apply()
    }

    private companion object {
        const val K_MODE = "mode"
        const val K_MANUAL = "manual_provider"
        const val K_BASE = "api_base_url"
        const val K_KEY = "api_key"
        const val K_QUALITY = "video_quality"
        const val K_AUDIO = "audio_only"
        const val K_BRIDGE = "bridge_enabled"
        const val K_ENDPOINTS = "backup_endpoints"
        const val K_BRIDGE_DIR = "bridge_dir"
        const val K_REG_URL = "registry_url"
        const val K_REG_TTL = "registry_ttl_h"
        const val K_REG_AUTO = "registry_auto"
        const val K_REG_ANY = "registry_any_host"
        const val K_PICKER = "picker_mode"
        const val K_SYS_FALLBACK = "auto_system_fallback"
    }
}
