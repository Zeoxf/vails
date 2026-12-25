package com.vails.core.downloader

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Template nama berkas hasil unduhan. Token: {name} {platform} {date}. Ekstensi asli selalu dipakai. */
object NameTemplate {
    const val DEFAULT = "{name}"

    fun apply(template: String, fileName: String, platform: String, now: Long = System.currentTimeMillis()): String {
        if (template == DEFAULT) return fileName
        val ext = if ('.' in fileName) "." + fileName.substringAfterLast('.') else ""
        val stem = template
            .replace("{platform}", platform.ifEmpty { "web" })
            .replace("{date}", SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now)))
            .replace("{name}", fileName.removeSuffix(ext))
            .replace(Regex("""[/\\:*?"<>|\p{Cntrl}]"""), "_")
            .trim().trimStart('.')
            .take(120)
        return if (stem.isEmpty()) fileName else stem + ext
    }
}
