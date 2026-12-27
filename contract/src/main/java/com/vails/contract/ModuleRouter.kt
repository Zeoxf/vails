package com.vails.contract

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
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

    /** Diisi core (indeks pustaka). Tanpa resolver, aksi berbasis id aset mengembalikan Failure yang jelas. */
    @Volatile
    var assetResolver: AssetResolver? = null
        get() = field ?: defaultAssetResolver

    /** Tujuan handoff dari aset. SHARE = chooser sistem (bukan modul). */
    enum class HandoffTarget { CONVERTER, EDITOR, ART, SHARE }

    // Monolith tanpa kelas fitur (dibangun tanpa modul itu) memakai APK plugin bila terpasang.
    private fun inProcess(module: ModuleId) =
        module.isCore || (mode == Mode.MONOLITH && loadEntry(module) != null)

    /** Status untuk UI. Pada split, status plugin hanya "terpasang atau tidak". */
    fun statusOf(module: ModuleId): ModuleStatus =
        if (inProcess(module)) {
            loadEntry(module)?.status ?: ModuleStatus.NOT_INSTALLED
        } else {
            if (isInstalled(module.pluginPackage!!)) ModuleStatus.AVAILABLE else ModuleStatus.NOT_INSTALLED
        }

    /** Aksi yang ditangani modul (kosong bila plugin split belum terpasang / entry tak ditemukan). */
    fun actionsOf(module: ModuleId): Set<String> =
        if (inProcess(module)) loadEntry(module)?.capabilities ?: emptySet()
        else if (isInstalled(module.pluginPackage!!)) setOf(ModuleActions.OPEN) else emptySet()

    /** Handshake kapabilitas semua modul untuk badge UI. */
    fun getCapabilities(ctx: CapabilityContext = CapabilityContext()): List<ModuleCapability> =
        CapabilityHandshake.build(this, ctx)

    // ---- Aksi aset 1.1.8 ------------------------------------------------------------------

    private fun assetOrFailure(id: String): Pair<MediaAsset?, ModuleResult.Failure?> {
        val resolver = assetResolver
            ?: return null to ModuleResult.Failure("Pustaka aset belum siap (resolver belum dipasang)")
        val asset = resolver.resolve(id)
            ?: return null to ModuleResult.Failure("Aset tidak ditemukan: $id")
        return asset to null
    }

    /** Buka aset di Viewer, opsional langsung di [positionMs]. */
    fun openAsset(id: String, positionMs: Long? = null): ModuleResult {
        val (asset, fail) = assetOrFailure(id)
        if (asset == null) return fail!!
        val params = HashMap<String, String>()
        params[ModuleParams.ASSET_ID] = asset.id
        positionMs?.let { params[ModuleParams.POSITION_MS] = it.coerceAtLeast(0L).toString() }
        return route(ModuleId.VIEWER, ModulePayload(ModuleActions.OPEN_ASSET, listOf(Uri.parse(asset.uri)), params))
    }

    /** Buka laci catatan untuk aset [id]. */
    fun openNotesFor(id: String): ModuleResult {
        val (asset, fail) = assetOrFailure(id)
        if (asset == null) return fail!!
        return route(
            ModuleId.VIEWER,
            ModulePayload(ModuleActions.OPEN_NOTES, listOf(Uri.parse(asset.uri)), mapOf(ModuleParams.ASSET_ID to asset.id)),
        )
    }

    /** Buka catatan yang menempel ke URL sumber (mis. item masih di antrean, belum jadi aset). */
    fun openNotesForSource(sourceUrl: String): ModuleResult =
        route(ModuleId.VIEWER, ModulePayload(ModuleActions.OPEN_NOTES, params = mapOf(ModuleParams.SOURCE_URL to sourceUrl)))

    /** Minta Viewer menangkap frame/layar aset [id] pada [positionMs]. */
    fun captureFrame(id: String, positionMs: Long): ModuleResult {
        val (asset, fail) = assetOrFailure(id)
        if (asset == null) return fail!!
        return route(
            ModuleId.VIEWER,
            ModulePayload(
                ModuleActions.CAPTURE_FRAME,
                listOf(Uri.parse(asset.uri)),
                mapOf(ModuleParams.ASSET_ID to asset.id, ModuleParams.POSITION_MS to positionMs.coerceAtLeast(0L).toString()),
            ),
        )
    }

    /** Buka Editor langsung pada [tier]; [uri] opsional. */
    fun openEditor(tier: String?, uri: Uri? = null): ModuleResult = route(
        ModuleId.EDITOR,
        ModulePayload(
            ModuleActions.EDIT,
            listOfNotNull(uri),
            tier?.let { mapOf(EditorCapabilities.PARAM_TIER to it) } ?: emptyMap(),
        ),
    )

    /** Serahkan aset ke Converter/Editor/Art atau chooser Bagikan. */
    fun handoffToFeature(id: String, target: HandoffTarget): ModuleResult {
        val (asset, fail) = assetOrFailure(id)
        if (asset == null) return fail!!
        val uri = Uri.parse(asset.uri)
        return when (target) {
            HandoffTarget.SHARE -> share(asset, uri)
            else -> {
                val (module, action) = when (target) {
                    HandoffTarget.CONVERTER -> ModuleId.CONVERTER to ModuleActions.CONVERT
                    HandoffTarget.EDITOR -> ModuleId.EDITOR to ModuleActions.EDIT
                    else -> ModuleId.ART to ModuleActions.OPEN
                }
                route(
                    module,
                    ModulePayload(
                        action,
                        listOf(uri),
                        mapOf(
                            ModuleParams.ASSET_ID to asset.id,
                            ModuleParams.FROM_MODULE to ModuleId.VIEWER.id,
                            ModuleParams.TARGET to target.name,
                        ),
                    ),
                )
            }
        }
    }

    /** Kirim permintaan konversi ke Converter. Core cukup membangun [ConversionRequest]. */
    fun convert(request: ConversionRequest): ModuleResult =
        route(ModuleId.CONVERTER, ModulePayload(ModuleActions.CONVERT, request.inputs.map { it.uri }, request.toParams()))

    /** Handoff banyak aset (multi-select Album/Downloader) sekaligus ke Converter. */
    fun convertAssets(ids: List<String>, presetId: String? = null, clipInMs: Long? = null, clipOutMs: Long? = null): ModuleResult {
        if (ids.isEmpty()) return ModuleResult.Failure("Tidak ada aset yang dipilih")
        val assets = ids.map { id ->
            val (asset, fail) = assetOrFailure(id)
            asset ?: return fail!!
        }
        val params = buildMap {
            put(ModuleParams.FROM_MODULE, ModuleId.VIEWER.id)
            put(ConverterParams.ASSET_IDS, ids.joinToString(","))
            presetId?.let { put(ConverterParams.PRESET_ID, it) }
            clipInMs?.let { put(ConverterParams.CLIP_IN_MS, it.toString()) }
            clipOutMs?.let { put(ConverterParams.CLIP_OUT_MS, it.toString()) }
        }
        return route(ModuleId.CONVERTER, ModulePayload(ModuleActions.CONVERT, assets.map { Uri.parse(it.uri) }, params))
    }

    /** Bagikan berkas saja (tanpa sourceUrl/caption) — redaksi teks ada di [Redactor]. */
    private fun share(asset: MediaAsset, uri: Uri): ModuleResult {
        if (uri.scheme != "content") return ModuleResult.Failure("Hanya berkas content:// yang bisa dibagikan")
        val send = Intent(Intent.ACTION_SEND).apply {
            type = asset.mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, asset.title).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(chooser)
            ModuleResult.Launched
        } catch (e: ActivityNotFoundException) {
            ModuleResult.Failure("Tidak ada aplikasi untuk berbagi", e)
        }
    }

    /** Stage tertanam milik modul, atau null bila modul tidak menyediakannya. */
    fun createStage(module: ModuleId, activity: Activity, container: android.view.ViewGroup): EmbeddedStage? =
        (loadEntry(module) as? StageProvider)?.createStage(activity, container)

    fun route(module: ModuleId, payload: ModulePayload = ModulePayload()): ModuleResult = try {
        if (inProcess(module)) routeInProcess(module, payload) else routeViaIntent(module, payload)
    } catch (e: ActivityNotFoundException) {
        logRoute(module.id, e)
        // Mode split gagal: pakai entry monolith yang ikut di APK ini.
        if (!inProcess(module)) runCatching { routeInProcess(module, payload) }
            .getOrElse { ModuleResult.Failure("Aktivitas ${module.id} tidak ditemukan; pasang ulang APK", e) }
        else ModuleResult.Failure("Aktivitas ${module.id} tidak ditemukan; pasang ulang APK", e)
    } catch (e: SecurityException) {
        logRoute(module.id, e)
        ModuleResult.Failure("Ditolak sistem (izin/signature tidak cocok)", e)
    } catch (e: RuntimeException) {
        Failures.report(module.id, "rute ${payload.action}", e)
        ModuleResult.Failure("Modul ${module.id} gagal dijalankan", e)
    } catch (e: LinkageError) {
        Failures.report(module.id, "rute ${payload.action}", e)
        ModuleResult.Failure("Modul ${module.id} tidak bisa dimuat")
    }

    /** Layar Impor Paket milik core; fitur membukanya lewat sini tanpa mengimpor kelas core. */
    fun openPackageManager(): ModuleResult = try {
        val intent = Intent().setComponent(ComponentName(context.packageName, PACKAGE_SCREEN))
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        ModuleResult.Launched
    } catch (e: ActivityNotFoundException) {
        logRoute("package", e)
        ModuleResult.Failure("Layar Impor Paket tidak ditemukan", e)
    }

    private fun logRoute(target: String, e: Exception) {
        android.util.Log.w("VailsRouter", Redactor.text("Rute $target gagal: ${e.message}"))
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
    /** Kelas bawaan lebih dulu; bila tidak ada, cari di modul unduhan. */
    private fun entryClass(name: String): Class<*> = try {
        Class.forName(name)
    } catch (e: ClassNotFoundException) {
        Class.forName(name, true, moduleLoader?.invoke(name) ?: throw e)
    }

    private fun loadEntry(module: ModuleId): ModuleEntry? {
        entries[module]?.let { return it }
        return try {
            (entryClass(module.entryClass).getDeclaredConstructor().newInstance() as? ModuleEntry)
                ?.also { entries[module] = it }
        } catch (e: ReflectiveOperationException) {
            null
        } catch (e: LinkageError) {
            Failures.report(module.id, "muat entry", e)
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
        /** Dipasang host: pemuat kelas modul unduhan. */
        @Volatile
        var moduleLoader: ((String) -> ClassLoader?)? = null

        /** Resolver bersama untuk semua instance router (dipasang sekali di VailsApp). */
        @Volatile
        var defaultAssetResolver: AssetResolver? = null

        @Volatile
        var defaultAssetSink: AssetSink? = null

        @Volatile
        var defaultViewStyler: ViewStyler? = null

        private val engineListeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
        fun addEngineListener(l: () -> Unit) { engineListeners.add(l) }
        fun removeEngineListener(l: () -> Unit) { engineListeners.remove(l) }
        /** Dipanggil di main thread setelah mesin dipasang atau dicopot. */
        fun notifyEngineChanged() = engineListeners.forEach { it() }

        private const val PACKAGE_SCREEN = "com.vails.core.pkg.ImportScreen"
        const val EXTRA_MODULE_ID = "com.vails.extra.MODULE_ID"
        const val EXTRA_ACTION = "com.vails.extra.ACTION"
        const val EXTRA_PARAMS = "com.vails.extra.PARAMS"
    }
}
