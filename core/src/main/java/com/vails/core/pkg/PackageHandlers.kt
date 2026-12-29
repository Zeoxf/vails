package com.vails.core.pkg

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.vails.contract.HandlerResult
import com.vails.contract.JsonInstalledRegistry
import com.vails.contract.ModuleActions
import com.vails.contract.ModuleId
import com.vails.contract.ModuleParams
import com.vails.contract.ModulePayload
import com.vails.contract.ModuleResult
import com.vails.contract.ModuleRouter
import com.vails.contract.PackageDispatcher
import com.vails.contract.PackageHandler
import com.vails.contract.PackageImporter
import com.vails.contract.PackageTypes
import com.vails.contract.VailsFiles
import com.vails.core.downloader.registry.ProviderSource
import com.vails.core.downloader.registry.RegistryValidator
import com.vails.core.downloader.registry.UserRegistryEditor
import com.vails.core.theme.ThemeImporter
import com.vails.core.theme.ThemeManager
import com.vails.core.theme.ThemeRegistry
import java.io.File

class ThemePackHandler(
    private val registry: () -> ThemeRegistry,
    private val reload: () -> Unit,
) : PackageHandler {
    override val type = PackageTypes.THEME_PACK

    override fun install(dir: File, previous: List<String>): HandlerResult =
        when (val r = ThemeImporter.installDir(registry(), dir) { it in previous }) {
            is ThemeRegistry.InstallResult.Error -> HandlerResult.Rejected(r.reason)
            is ThemeRegistry.InstallResult.Ok -> {
                reload()
                HandlerResult.Ok(listOf(r.entry.spec.id))
            }
        }

    override fun commit(previous: List<String>, receipt: List<String>) = uninstall(previous - receipt.toSet())

    override fun uninstall(receipt: List<String>) {
        if (receipt.isEmpty()) return
        receipt.forEach { registry().delete(it) }
        reload()
    }
}

/** packs/<id>/providers.json, format sama dengan registry Raw. */
class ProviderBundleHandler(private val editor: () -> UserRegistryEditor) : PackageHandler {
    override val type = PackageTypes.PROVIDER_BUNDLE

    override fun install(dir: File, previous: List<String>): HandlerResult {
        val file = File(dir, "providers.json")
        if (!file.isFile || file.length() > RegistryValidator.MAX_BYTES) return HandlerResult.Rejected("providers.json hilang atau terlalu besar")
        return when (val p = RegistryValidator.parse(file.readBytes(), ProviderSource.USER)) {
            is RegistryValidator.ParseResult.Error -> HandlerResult.Rejected(p.message)
            is RegistryValidator.ParseResult.Ok -> {
                if (p.rejected.isNotEmpty()) return HandlerResult.Rejected("provider ditolak: ${p.rejected.first()}")
                editor().installBundle(p.doc.providers, previous.toSet())?.let { return HandlerResult.Rejected(it) }
                HandlerResult.Ok(p.doc.providers.map { it.id })
            }
        }
    }

    override fun uninstall(receipt: List<String>) = editor().removeBundle(receipt.toSet())
}

/** Preset tetap di packs/<id>; modul Converter hanya dihubungi lewat [ModuleRouter]. */
class ConverterPresetHandler(
    private val mode: () -> ModuleRouter.Mode,
    private val route: (ModuleId, ModulePayload) -> ModuleResult,
) : PackageHandler {
    override val type = PackageTypes.CONVERTER_PRESET

    override fun install(dir: File, previous: List<String>): HandlerResult {
        if (mode() != ModuleRouter.Mode.MONOLITH) return HandlerResult.Rejected("CONVERTER_PRESET belum didukung pada mode split")
        val r = route(
            ModuleId.CONVERTER,
            ModulePayload(ModuleActions.IMPORT_PRESET, params = mapOf(ModuleParams.PACK_DIR to dir.absolutePath)),
        )
        return when (r) {
            is ModuleResult.Success -> HandlerResult.Ok()
            is ModuleResult.Failure -> HandlerResult.Rejected(r.reason)
            else -> HandlerResult.Rejected("Modul Converter tidak tersedia")
        }
    }
}

/** Cukup divalidasi; stage Editor membaca langsung dari packs/<id>. */
internal class EditorPresetHandler : PackageHandler {
    override val type = PackageTypes.EDITOR_PRESET

    override fun install(dir: File, previous: List<String>): HandlerResult = try {
        com.vails.contract.EditorPresets.parse(dir)
        HandlerResult.Ok()
    } catch (e: Exception) {
        HandlerResult.Rejected("editor-presets.json tidak valid: ${e.message}")
    }
}

object PackageImporters {
    @Volatile private var recovered = false

    fun create(context: Context, editor: () -> UserRegistryEditor): PackageImporter {
        val app = context.applicationContext
        @Suppress("DEPRECATION")
        val info = app.packageManager.getPackageInfo(app.packageName, 0)
        @Suppress("DEPRECATION")
        val version = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        val router = ModuleRouter(app)
        val main = Handler(Looper.getMainLooper())
        val handlers = listOf(
            ThemePackHandler({ ThemeManager.registry }) { main.post { ThemeManager.reload() } },
            ProviderBundleHandler(editor),
            EditorPresetHandler(),
            ConverterPresetHandler({ router.mode }) { module, payload -> router.route(module, payload) },
        )
        val importer = PackageImporter(
            VailsFiles.packsDir(app),
            JsonInstalledRegistry(File(app.filesDir, "installed_packages.json")),
            version,
            Build.SUPPORTED_ABIS.toList(),
            PackageDispatcher(handlers),
        )
        // Sekali per proses, supaya tidak mengganggu pemasangan yang sedang berjalan.
        if (!recovered) {
            recovered = true
            runCatching { importer.recover() }
        }
        return importer
    }
}
