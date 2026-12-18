package com.vails.contract

import android.content.Context
import android.net.Uri

/** Kontrak antara UI core dan modul fitur. Satu-satunya jembatan: [ModuleRouter]. */
object ModuleActions {
    const val OPEN = "open"
    const val CONVERT = "convert"
    const val EDIT = "edit"
}

/** Identitas modul + info yang dibutuhkan mode monolith (entryClass) dan split (plugin APK). */
enum class ModuleId(
    val id: String,
    val displayName: String,
    /** Mode monolith: nama kelas ModuleEntry penuh, dimuat lewat reflection. */
    val entryClass: String,
    /** Mode split: applicationId plugin APK. */
    val pluginPackage: String,
    /** Mode split: Activity penerima Intent eksplisit di plugin APK. */
    val pluginActivity: String,
) {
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
    ),
}

/** Payload aksi. Berkas masukan selalu berupa content:// URI (lihat FileProvider). */
data class ModulePayload(
    val action: String = ModuleActions.OPEN,
    val inputUris: List<Uri> = emptyList(),
    val params: Map<String, String> = emptyMap(),
)

sealed class ModuleResult {
    data class Success(val message: String, val outputUris: List<Uri> = emptyList()) : ModuleResult()

    /** Mode split: plugin APK belum terpasang. */
    data class NotInstalled(val module: ModuleId) : ModuleResult()

    data class Failure(val reason: String, val cause: Throwable? = null) : ModuleResult()
}

/** Diimplementasikan oleh tiap fitur. Wajib punya konstruktor tanpa argumen. */
interface ModuleEntry {
    val moduleId: ModuleId
    fun execute(context: Context, payload: ModulePayload): ModuleResult
}
