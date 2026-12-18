package com.vails.core.provider

import android.content.Context
import android.net.Uri
import android.os.Environment
import androidx.core.content.FileProvider
import java.io.File

object VailsFiles {
    fun authority(context: Context) = "${context.packageName}.fileprovider"

    /** content:// URI aman untuk dibagikan ke aplikasi/plugin lain (lihat res/xml/file_paths.xml). */
    fun uriFor(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, authority(context), file)

    /** Folder hasil unduhan (tanpa izin storage). */
    fun downloadsDir(context: Context): File {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(context.filesDir, "downloads")
        dir.mkdirs()
        return dir
    }
}
