package com.vails.contract

/** Opsi redaksi saat share/capture/inspector. Semua default AKTIF (aman dulu). */
data class RedactionOptions(
    val hideSourceUrl: Boolean = true,
    val hideHandles: Boolean = true,
    val hidePrivateNotes: Boolean = true,
)

/**
 * Safe Redaction (Kotlin murni). Hanya mengubah salinan data untuk keluaran (share/capture);
 * data asli di penyimpanan tidak diubah.
 */
object Redactor {
    const val URL_MASK = "[sumber disembunyikan]"
    private val URL_REGEX = Regex("""https?://[^\s<>"')\]]+""", RegexOption.IGNORE_CASE)
    private val HANDLE_REGEX = Regex("""(?<![\w.])@[A-Za-z0-9_.]{2,30}""")

    fun maskUrls(text: String): String = URL_REGEX.replace(text, URL_MASK)

    fun maskHandles(text: String): String = HANDLE_REGEX.replace(text) { m ->
        "@" + "•".repeat(minOf(m.value.length - 1, 6))
    }

    fun text(text: String, opts: RedactionOptions = RedactionOptions()): String {
        var out = text
        if (opts.hideSourceUrl) out = maskUrls(out)
        if (opts.hideHandles) out = maskHandles(out)
        return out
    }

    fun asset(a: MediaAsset, opts: RedactionOptions = RedactionOptions()): MediaAsset = a.copy(
        sourceUrl = if (opts.hideSourceUrl) null else a.sourceUrl,
        caption = text(a.caption, opts),
        title = text(a.title, opts),
    )

    /** null = catatan harus dibuang dari keluaran (privat). */
    fun note(n: MediaNote, opts: RedactionOptions = RedactionOptions()): MediaNote? {
        if (opts.hidePrivateNotes && n.isPrivate) return null
        return n.copy(
            targetSourceUrl = if (opts.hideSourceUrl) null else n.targetSourceUrl,
            title = text(n.title, opts),
            bodyMd = text(n.bodyMd, opts),
        )
    }
}

/**
 * Pembersih log untuk tombol "Copy Sanitized Log": menyembunyikan token, kunci API, parameter rahasia di URL,
 * email, dan path perangkat. SHA-256 (64 hex) sengaja dibiarkan karena berguna untuk debug dan bukan rahasia.
 */
object LogSanitizer {
    private const val MASK = "[REDACTED]"

    private val BEARER = Regex("""(?i)\b(bearer|basic)\s+[A-Za-z0-9._~+/=-]{8,}""")
    private val JWT = Regex("""\beyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]*""")
    private val KEY_VALUE = Regex(
        """(?i)\b(api[_-]?key|apikey|access[_-]?token|refresh[_-]?token|token|secret|password|passwd|authorization|signature|sig|x-api-key|key)\b(\s*[:=]\s*)("?)[^\s"&,;]+"""
    )
    private val URL_SECRET_PARAM = Regex(
        """(?i)([?&](?:api[_-]?key|apikey|access[_-]?token|token|key|sig|signature|auth|password|secret)=)[^&\s#]+"""
    )
    private val EMAIL = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    private val PATH = Regex(
        """(?:/storage/emulated/\d+|/storage/[A-Za-z0-9-]+|/sdcard|/data/user/\d+|/data/data|/data/media/\d+|/mnt/[A-Za-z0-9_-]+|/home/[A-Za-z0-9_.-]+)(?:/[^\s"'),;:]+)*"""
    )

    fun sanitize(input: String): String {
        var s = input
        s = JWT.replace(s, MASK)
        s = BEARER.replace(s) { m -> m.groupValues[1] + " " + MASK }
        s = URL_SECRET_PARAM.replace(s) { m -> m.groupValues[1] + MASK }
        s = KEY_VALUE.replace(s) { m -> m.groupValues[1] + m.groupValues[2] + m.groupValues[3] + MASK }
        s = EMAIL.replace(s, MASK)
        s = PATH.replace(s) { m ->
            val name = m.value.trimEnd('/').substringAfterLast('/')
            if (name.contains('.')) "<path>/$name" else "<path>"
        }
        return s
    }
}
