package com.vails.contract

import android.content.Context
import android.net.Uri

/** Kontrak antara UI core dan modul fitur. Satu-satunya jembatan: [ModuleRouter]. */
object ModuleActions {
    const val OPEN = "open"
    const val CONVERT = "convert"
    const val EDIT = "edit"
}

/** Status modul yang ditampilkan di UI. */
enum class ModuleStatus(val label: String) {
    AVAILABLE("Tersedia"),
    PLACEHOLDER("Placeholder"),
    NOT_INSTALLED("Belum terpasang"),
}

/**
 * Identitas modul. Modul "core" (pluginPackage == null) selalu berjalan in-process;
 * modul fitur bisa dipecah menjadi plugin APK pada mode split.
 */
enum class ModuleId(
    val id: String,
    val displayName: String,
    /** Nama kelas ModuleEntry penuh, dimuat lewat reflection (core tidak meng-import fitur). */
    val entryClass: String,
    /** Mode split: applicationId plugin APK. null = bagian dari core. */
    val pluginPackage: String?,
    /** Mode split: Activity penerima Intent eksplisit di plugin APK. */
    val pluginActivity: String?,
) {
    VIEWER("viewer", "Viewer", "com.vails.core.viewer.ViewerEntry", null, null),
    DOWNLOADER("downloader", "Downloader", "com.vails.core.downloader.DownloaderEntry", null, null),
    CONVERTER(
        "converter", "Converter",
        "com.vails.features.converter.ConverterEntry",
        "com.vails.pkg.converter", "com.vails.pkg.converter.EntryActivity",
    ),
    EDITOR(
        "editor", "Editor",
        "com.vails.features.editor.EditorEntry",
        "com.vails.pkg.editor", "com.vails.pkg.editor.EntryActivity",
    ),
    ART(
        "art", "Art",
        "com.vails.features.art.ArtEntry",
        "com.vails.pkg.art", "com.vails.pkg.art.EntryActivity",
    );

    val isCore: Boolean get() = pluginPackage == null
}

/** Payload aksi. Berkas masukan selalu berupa content:// URI (lihat VailsFiles / FileProvider). */
data class ModulePayload(
    val action: String = ModuleActions.OPEN,
    val inputUris: List<Uri> = emptyList(),
    val params: Map<String, String> = emptyMap(),
)

sealed class ModuleResult {
    /** Layar modul sudah diluncurkan. */
    object Launched : ModuleResult()

    data class Success(val message: String, val outputUris: List<Uri> = emptyList()) : ModuleResult()

    /** Mode split: plugin APK belum terpasang. */
    data class NotInstalled(val module: ModuleId) : ModuleResult()

    data class Failure(val reason: String, val cause: Throwable? = null) : ModuleResult()
}

/** Diimplementasikan oleh tiap modul. Wajib punya konstruktor tanpa argumen. */
interface ModuleEntry {
    val moduleId: ModuleId
    val status: ModuleStatus
    fun execute(context: Context, payload: ModulePayload): ModuleResult
}
