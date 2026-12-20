package com.vails.core.downloader.exec

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.vails.contract.ModuleActions
import com.vails.contract.ModuleId
import com.vails.contract.ModulePayload
import com.vails.contract.ModuleResult
import com.vails.contract.ModuleRouter
import com.vails.core.downloader.DownloadEntry
import com.vails.core.downloader.DownloadMime

/**
 * Mengirim hasil unduhan ke modul lain. Buka di Viewer HANYA lewat [ModuleRouter] (event "download.done");
 * Bagikan lewat chooser sistem dengan izin baca sementara. core/ tidak meng-import features/.
 */
class OutputDispatcher(
    private val context: Context,
    private val router: ModuleRouter,
) {
    fun open(entry: DownloadEntry): ModuleResult {
        val uri = usableUri(entry) ?: return ModuleResult.Failure("Berkas hasil sudah tidak ada atau belum tersedia")
        return router.route(
            ModuleId.VIEWER,
            ModulePayload(
                ModuleActions.OPEN,
                listOf(uri),
                mapOf("source" to "downloader", "event" to "download.done", "downloadId" to entry.id),
            ),
        )
    }

    fun share(entry: DownloadEntry): ModuleResult {
        val uri = usableUri(entry) ?: return ModuleResult.Failure("Berkas hasil sudah tidak ada atau belum tersedia")
        val mime = DownloadMime.forName(entry.outputName ?: entry.fileName) ?: DownloadMime.OCTET
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, entry.outputName ?: entry.fileName).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(chooser)
            ModuleResult.Launched
        } catch (e: android.content.ActivityNotFoundException) {
            ModuleResult.Failure("Tidak ada aplikasi untuk berbagi", e)
        }
    }

    /** URI hasil bila masih bisa dibuka (FileProvider atau MediaStore); null bila berkas sudah hilang. */
    private fun usableUri(entry: DownloadEntry): Uri? {
        val uri = entry.outputUri?.let { Uri.parse(it) } ?: return null
        return try {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.close() ?: return null
            uri
        } catch (e: Exception) {
            null
        }
    }
}
