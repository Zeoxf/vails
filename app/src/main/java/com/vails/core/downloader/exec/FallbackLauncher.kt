package com.vails.core.downloader.exec

import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import com.vails.core.downloader.DownloadEntry
import com.vails.core.downloader.UrlRules

/**
 * Jalur terakhir bila semua provider internal gagal/diblokir. Semuanya inisiatif pengguna (dipanggil dari menu item
 * yang FAILED), tidak ada yang berjalan otomatis:
 *  1. [downloadManager]  — Android DownloadManager mengunduh URL media hasil resolve (atau tautan berkas langsung).
 *  2. [openInBrowser]    — buka tautan asli di browser (mis. untuk situs yang butuh login/CAPTCHA).
 *  3. [shareToOtherApp]  — kirim tautan ke aplikasi downloader/APK mana pun yang terpasang (menu bagikan sistem).
 * Berkas DownloadManager masuk folder Download/Vails dan TIDAK melewati verifikasi SHA-256/ZipGuard milik Vails.
 */
object FallbackLauncher {

    /** URL yang masuk akal untuk DownloadManager: hasil resolve, atau tautan berkas langsung. null bila tak ada. */
    fun dmUrl(e: DownloadEntry): String? {
        val u = e.resolvedUrl ?: e.url.takeIf { UrlRules.hasDirectFileExtension(it) }
        return u?.let { UrlRules.withoutFragment(it) }?.takeIf { UrlRules.validate(it) == null }
    }

    fun fileNameFor(e: DownloadEntry, url: String): String {
        val base = UrlRules.sanitizeName(e.outputName ?: e.fileName) ?: "vails_download"
        if ('.' in base.trimStart('.')) return base
        val ext = UrlRules.extensionOf(url).ifEmpty { "mp4" }
        return "$base.$ext"
    }

    /** null = berhasil diantrekan; selain itu pesan galat untuk toast. */
    fun downloadManager(context: Context, e: DownloadEntry): String? {
        val url = dmUrl(e) ?: return "Belum ada URL media langsung untuk DownloadManager — coba browser atau aplikasi downloader lain"
        val name = fileNameFor(e, url)
        return try {
            val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val req = DownloadManager.Request(Uri.parse(url))
                .setTitle(name)
                .setDescription("Vails — jalur cadangan")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "Vails/$name")
                .addRequestHeader("User-Agent", BROWSER_UA)
                .addRequestHeader("Referer", Uri.parse(url).let { "${it.scheme}://${it.host}/" })
            dm.enqueue(req)
            null
        } catch (ex: SecurityException) {
            "DownloadManager ditolak sistem: ${ex.message}"
        } catch (ex: IllegalArgumentException) {
            "DownloadManager tidak bisa memakai URL ini: ${ex.message}"
        } catch (ex: RuntimeException) {
            "DownloadManager gagal: ${ex.message}"
        }
    }

    fun openInBrowser(context: Context, url: String): Boolean = start(context, Intent(Intent.ACTION_VIEW, Uri.parse(UrlRules.withoutFragment(url))))

    fun shareToOtherApp(context: Context, url: String): Boolean {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, UrlRules.withoutFragment(url))
        return start(context, Intent.createChooser(send, "Kirim tautan ke aplikasi downloader"))
    }

    private fun start(context: Context, intent: Intent): Boolean = try {
        if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        false
    }

    private const val BROWSER_UA =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Mobile Safari/537.36"
}
