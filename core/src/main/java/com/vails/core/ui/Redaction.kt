package com.vails.core.ui

import android.app.Activity
import android.content.Context
import com.vails.core.viewer.GestureZonePrefs

/** Masking teks sensitif (URL, path, nama berkas media) untuk toast/sheet saat Redaksi aktif. */
object Redaction {
    private val URL = Regex("""(?:https?|content|file)://\S+""", RegexOption.IGNORE_CASE)
    private val PATH = Regex("""(?:/storage|/data|/sdcard)/\S+""")
    private val FILE = Regex("""[^\s"/\\]+\.(mp4|mkv|webm|mov|mp3|m4a|aac|ogg|wav|flac|jpe?g|png|webp|gif|zip)\b""", RegexOption.IGNORE_CASE)

    fun active(context: Context): Boolean = GestureZonePrefs.redact(context)

    fun mask(context: Context, text: CharSequence): CharSequence {
        if (!active(context)) return text
        val noUrl = URL.replace(text, "[tautan disamarkan]")
        val noPath = PATH.replace(noUrl, "[path disamarkan]")
        val noFile = FILE.replace(noPath) { "•••." + it.groupValues[1] }
        return com.vails.contract.Redactor.maskHandles(noFile)
    }

    /** Untuk nama/judul utuh (boleh mengandung spasi). */
    fun name(context: Context, value: String): String = if (active(context)) "(disamarkan)" else value

    /** Aksi yang menampilkan isi sensitif (mis. form rename) minta izin dulu saat Redaksi aktif. */
    fun guard(activity: Activity, action: () -> Unit) {
        if (!active(activity)) {
            action()
            return
        }
        VailsSheet(activity, "Redaksi aktif").apply {
            text("Form ini menampilkan nama dan tautan asli.")
            button("Tampilkan sekali ini") { action() }
            button("Batal") {}
        }.show()
    }
}
