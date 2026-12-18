package com.vails.core.downloader

import android.net.Uri
import java.io.File

object FileNames {
    private val UNSAFE = Regex("[^A-Za-z0-9._-]")

    fun sanitize(name: String?): String {
        val cleaned = (name ?: "").replace(UNSAFE, "_").trimStart('.').take(100)
        return cleaned.ifEmpty { "download.bin" }
    }

    fun fromUrl(url: String): String = sanitize(Uri.parse(url).lastPathSegment)

    fun uniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (candidate.exists()) {
            candidate = File(dir, "$base ($i)$ext")
            i++
        }
        return candidate
    }
}
