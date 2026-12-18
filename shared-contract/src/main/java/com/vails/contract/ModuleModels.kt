package com.vails.contract

import android.content.Context
import android.net.Uri

object ModuleIds {
    const val CONVERTER = "converter"
    const val EDITOR = "editor"
    const val ART = "art"
}

/** Deskripsi statis sebuah modul fitur (dipakai monolith maupun split). */
data class ModuleDescriptor(
    val id: String,
    val displayName: String,
    /** applicationId plugin APK saat mode split. */
    val pluginPackage: String,
    /** Nama kelas Activity penuh yang dibuka (di plugin APK maupun di monolith). */
    val pluginActivity: String,
    /** Nama kelas FeatureHandler penuh untuk mode monolith (dimuat via reflection). */
    val handlerClass: String,
)

data class ModuleRequest(
    val moduleId: String,
    val action: String = VailsContract.ACTION_OPEN,
    val inputUris: List<Uri> = emptyList(),
    val params: Map<String, String> = emptyMap(),
)

sealed class ModuleResult {
    /** Aktivitas modul sudah diluncurkan. */
    object Launched : ModuleResult()

    /** Pekerjaan selesai tanpa UI (mis. job konversi). */
    data class Completed(val message: String, val outputUris: List<Uri> = emptyList()) : ModuleResult()

    /** Mode split: plugin APK belum terpasang -> arahkan ke Package Manager. */
    data class NotInstalled(val descriptor: ModuleDescriptor) : ModuleResult()

    data class Failure(val reason: String, val cause: Throwable? = null) : ModuleResult()
}

/** Implementasi di tiap modul fitur; dipakai ModuleRouter pada mode monolith. */
interface FeatureHandler {
    val descriptor: ModuleDescriptor
    fun handle(context: Context, request: ModuleRequest): ModuleResult
}

object ModuleCatalog {
    val CONVERTER = ModuleDescriptor(
        id = ModuleIds.CONVERTER,
        displayName = "Converter",
        pluginPackage = "com.vails.pkg.converter",
        pluginActivity = "com.vails.features.converter.ConverterActivity",
        handlerClass = "com.vails.features.converter.ConverterHandler",
    )
    val EDITOR = ModuleDescriptor(
        id = ModuleIds.EDITOR,
        displayName = "Editor",
        pluginPackage = "com.vails.pkg.editor",
        pluginActivity = "com.vails.features.editor.EditorActivity",
        handlerClass = "com.vails.features.editor.EditorHandler",
    )
    val ART = ModuleDescriptor(
        id = ModuleIds.ART,
        displayName = "Art",
        pluginPackage = "com.vails.pkg.art",
        pluginActivity = "com.vails.features.art.ArtActivity",
        handlerClass = "com.vails.features.art.ArtHandler",
    )

    val all: List<ModuleDescriptor> = listOf(CONVERTER, EDITOR, ART)

    fun byId(id: String): ModuleDescriptor? = all.firstOrNull { it.id == id }
}
