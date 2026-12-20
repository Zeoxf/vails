package com.vails.contract

/**
 * Kontrak media bersama (1.1.8). Kotlin murni, TANPA dependensi Android, supaya kelak bisa pindah
 * ke modul `shared-contract` tanpa perubahan. Serialisasi JSON ada di [MediaJson].
 */

enum class AssetKind(val label: String) {
    VIDEO("Video"),
    PHOTO("Foto"),
    AUDIO("Audio");

    companion object {
        fun fromName(name: String?): AssetKind? = values().firstOrNull { it.name == name }

        fun fromMime(mime: String?): AssetKind? {
            val m = mime?.lowercase() ?: return null
            return when {
                m.startsWith("video/") -> VIDEO
                m.startsWith("image/") -> PHOTO
                m.startsWith("audio/") -> AUDIO
                else -> null
            }
        }
    }
}

/**
 * Satu berkas media yang dikenal Vails. [uri] disimpan sebagai String (content:// atau file di folder
 * aplikasi) agar kontrak tetap bebas Android. [durationMs] = 0 untuk foto.
 * [clipInMs]/[clipOutMs] = potongan non-destruktif (null = utuh).
 */
data class MediaAsset(
    val id: String,
    val uri: String,
    val mimeType: String,
    val kind: AssetKind,
    val title: String,
    val caption: String = "",
    val sourceUrl: String? = null,
    val providerUsed: String? = null,
    val sha256: String? = null,
    val durationMs: Long = 0L,
    val sizeBytes: Long = 0L,
    val capturedAt: Long = 0L,
    val clipInMs: Long? = null,
    val clipOutMs: Long? = null,
) {
    init {
        require(id.isNotBlank()) { "MediaAsset.id kosong" }
        if (clipInMs != null && clipOutMs != null) {
            require(clipInMs in 0 until clipOutMs) { "Klip tidak valid: in=$clipInMs out=$clipOutMs" }
        }
    }

    val hasClip: Boolean get() = clipInMs != null || clipOutMs != null
}

/**
 * Catatan yang menempel ke aset ([targetAssetId]), ke URL sumber ([targetSourceUrl], mis. saat masih di antrean),
 * atau berdiri sendiri (keduanya null). [timestampMs] = bookmark waktu (mis. "+ Note @ 00:42").
 * [isPrivate] = disembunyikan saat share/capture bila redaksi aktif (lihat [Redactor]).
 */
data class MediaNote(
    val noteId: String,
    val targetAssetId: String? = null,
    val targetSourceUrl: String? = null,
    val title: String = "",
    val bodyMd: String = "",
    val tags: List<String> = emptyList(),
    val templateId: String? = null,
    val timestampMs: Long? = null,
    val updatedAt: Long = 0L,
    val isPrivate: Boolean = false,
) {
    init {
        require(noteId.isNotBlank()) { "MediaNote.noteId kosong" }
        if (timestampMs != null) require(timestampMs >= 0) { "timestampMs negatif" }
    }

    val isStandalone: Boolean get() = targetAssetId == null && targetSourceUrl == null
}

/** Pembentukan "mm:ss" / "h:mm:ss" untuk bookmark waktu. */
object TimeFormat {
    fun clock(ms: Long): String {
        val total = (ms.coerceAtLeast(0L)) / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
    }
}
