package com.vails.core.downloader

import com.vails.contract.PackageSpec
import java.net.URI
import java.net.URISyntaxException

/**
 * Status satu item antrean. [isLive] = masih memakai slot antrean (belum selesai/gagal/batal).
 * Nilai lama (QUEUED, RUNNING, DONE, FAILED, CANCELED) tetap sama agar downloads_queue.json 1.1.x terbaca.
 */
enum class DownloadStatus(val label: String, val isLive: Boolean) {
    QUEUED("Antre", true),
    /** Mencari tautan media (rantai Primary API -> Backup -> Bridge ...). Sebelum RUNNING (unduh byte). */
    RESOLVING("Mencari", true),
    RUNNING("Berjalan", true),
    PAUSED("Dijeda", true),
    VERIFYING("Verifikasi", true),
    DONE("Selesai", false),
    FAILED("Gagal", false),
    CANCELED("Dibatalkan", false);

    val isTerminal: Boolean get() = !isLive

    companion object {
        /** Nilai tak dikenal -> CANCELED (aman: tidak memicu unduhan otomatis). */
        fun fromName(name: String?): DownloadStatus = values().firstOrNull { it.name == name } ?: CANCELED
    }
}

/** Chip target di UI. Menentukan strategi & kebijakan penyimpanan (lihat StrategyRegistry). */
enum class DownloadTarget(val label: String) {
    AUTO("Auto"),
    MEDIA("Media"),
    ARCHIVE("Archive"),
    PLUGIN("Plugin");

    companion object {
        fun fromName(name: String?): DownloadTarget = values().firstOrNull { it.name == name } ?: AUTO
    }
}

/** Metadata paket dari manifest (strategi ManifestPackage) untuk dipasang lewat PackageImporter. */
data class PackageMeta(val id: String, val versionCode: Long, val spec: PackageSpec = PackageSpec())

/**
 * Metadata berkas .part yang sudah lengkap, diserahkan strategi -> penjadwal -> Finalizer.
 * [expectedSha256] mis. dari manifest; [suggestedName]/[mimeHint] dari server (disaring lagi oleh Finalizer).
 */
data class FetchedFile(
    val expectedSha256: String? = null,
    val suggestedName: String? = null,
    val mimeHint: String? = null,
    val packageMeta: PackageMeta? = null,
)

data class DownloadEntry(
    val id: String,
    val url: String,
    val fileName: String,
    val sha256: String?,
    val status: DownloadStatus,
    val createdAt: Long,
    val target: DownloadTarget = DownloadTarget.AUTO,
    /** id strategi terpilih (direct-http / manifest-package / termux-bridge-job); null = belum dipilih. */
    val strategy: String? = null,
    val bytesDone: Long = 0L,
    /** -1 = tidak diketahui. Untuk TermuxBridgeJob: bytesDone = persen, bytesTotal = 100. */
    val bytesTotal: Long = -1L,
    /** Jumlah kegagalan berturut-turut tanpa kemajuan (dasar backoff). */
    val attempts: Int = 0,
    /** Waktu paling cepat dijalankan lagi (epoch ms); 0 = segera. */
    val nextRetryAt: Long = 0L,
    val error: String? = null,
    /** Nama berkas akhir (sudah unik) dan URI konten hasil commit (FileProvider atau MediaStore). */
    val outputName: String? = null,
    val outputUri: String? = null,
    /** Id job eksternal (Termux Bridge), supaya bisa dilanjutkan setelah aplikasi dibuka ulang. */
    val externalId: String? = null,
    /** id provider yang dipakai (direct-http / configurable-api / termux-bridge); dipertahankan antar-percobaan. */
    val provider: String? = null,
    /** Jejak tahap ringkas, mis. "API utama ✗ → API cadangan ✓ → Unduh ✓" (UI menambah "→ Disimpan" bila DONE). */
    val log: String? = null,
    /** URL media hasil resolve terakhir; dipakai fallback DownloadManager bila unduhan internal gagal. */
    val resolvedUrl: String? = null,
    /** Metadata dari API resolver (judul/caption/penulis); dipakai LibraryBridge untuk sidecar Pustaka. */
    val title: String? = null,
    val caption: String? = null,
    val author: String? = null,
    val updatedAt: Long = createdAt,
) {
    /** 0..100, atau -1 bila total belum diketahui. */
    val progressPercent: Int
        get() = if (bytesTotal > 0) ((bytesDone * 100) / bytesTotal).toInt().coerceIn(0, 100) else -1
}

/** Isian yang dikirim UI saat menekan Queue. Divalidasi oleh QueueStore. */
data class DownloadDraft(
    val url: String,
    val sha256: String? = null,
    val target: DownloadTarget = DownloadTarget.AUTO,
)

/** State tingkat panel (satu label untuk seluruh antrean). */
enum class DownloaderUiState(val label: String) {
    IDLE("Siap"),
    QUEUED("Antre"),
    RUNNING("Mengunduh"),
    PAUSED("Dijeda"),
    VERIFYING("Verifikasi"),
    DONE("Selesai"),
    FAILED("Gagal"),
}

data class DownloadSummary(
    val state: DownloaderUiState,
    val running: Int,
    val queued: Int,
    val paused: Int,
    val verifying: Int,
    val done: Int,
    val failed: Int,
) {
    val live: Int get() = running + queued + paused + verifying

    fun describe(): String {
        val parts = mutableListOf<String>()
        if (running > 0) parts += "$running berjalan"
        if (verifying > 0) parts += "$verifying verifikasi"
        if (queued > 0) parts += "$queued antre"
        if (paused > 0) parts += "$paused dijeda"
        if (parts.isNotEmpty()) return parts.joinToString(" · ")
        return when (state) {
            DownloaderUiState.DONE -> "$done selesai"
            DownloaderUiState.FAILED -> "$failed gagal"
            else -> "Antrean kosong"
        }
    }

    companion object {
        fun of(entries: List<DownloadEntry>): DownloadSummary {
            fun n(s: DownloadStatus) = entries.count { it.status == s }
            val running = n(DownloadStatus.RUNNING) + n(DownloadStatus.RESOLVING)
            val verifying = n(DownloadStatus.VERIFYING)
            val queued = n(DownloadStatus.QUEUED)
            val paused = n(DownloadStatus.PAUSED)
            val state = when {
                running > 0 -> DownloaderUiState.RUNNING
                verifying > 0 -> DownloaderUiState.VERIFYING
                queued > 0 -> DownloaderUiState.QUEUED
                paused > 0 -> DownloaderUiState.PAUSED
                else -> when (entries.filter { it.status == DownloadStatus.DONE || it.status == DownloadStatus.FAILED }
                    .maxByOrNull { it.updatedAt }?.status) {
                    DownloadStatus.DONE -> DownloaderUiState.DONE
                    DownloadStatus.FAILED -> DownloaderUiState.FAILED
                    else -> DownloaderUiState.IDLE
                }
            }
            return DownloadSummary(state, running, queued, paused, verifying, n(DownloadStatus.DONE), n(DownloadStatus.FAILED))
        }
    }
}

object UrlRules {
    const val MAX_URL_LENGTH = 2048
    private val UNSAFE = Regex("[^A-Za-z0-9._-]")
    private val HTTPS_PREFIX = Regex("^(https)://([^/?#]+)(.*)$", RegexOption.IGNORE_CASE)

    /** null = valid; selain itu pesan kesalahan. Hanya https, tanpa userinfo. */
    fun validate(raw: String): String? {
        val url = raw.trim()
        if (url.isEmpty()) return "URL kosong"
        if (url.length > MAX_URL_LENGTH) return "URL terlalu panjang"
        if (url.any { it.isWhitespace() || it.isISOControl() }) return "URL tidak boleh berisi spasi/karakter kontrol"
        val uri = try {
            URI(url)
        } catch (e: URISyntaxException) {
            return "Format URL tidak valid"
        }
        if (uri.scheme?.lowercase() != "https") return "Hanya URL https:// yang didukung"
        if (uri.host.isNullOrBlank()) return "URL tidak punya host"
        if (uri.userInfo != null) return "URL dengan user:password tidak diizinkan"
        return null
    }

    /** Kunci dedup: skema+host huruf kecil, tanpa port 443; path/query/fragment apa adanya. */
    fun normalize(raw: String): String {
        val url = raw.trim()
        val m = HTTPS_PREFIX.matchEntire(url) ?: return url
        val authority = m.groupValues[2].lowercase().removeSuffix(":443")
        return "https://$authority${m.groupValues[3]}"
    }

    fun withoutFragment(url: String): String = url.substringBefore('#')

    /** Fragmen URL (setelah '#') atau null. Dipakai ManifestPackage untuk memilih id paket. */
    fun fragmentOf(url: String): String? = if ('#' in url) url.substringAfter('#').ifEmpty { null } else null

    private fun pathOf(url: String): String = try {
        URI(withoutFragment(url).trim()).path.orEmpty()
    } catch (e: URISyntaxException) {
        ""
    }

    /** Ekstensi huruf kecil dari segmen terakhir path (tanpa titik), atau "". */
    fun extensionOf(url: String): String {
        val last = pathOf(url).substringAfterLast('/')
        return if ('.' in last) last.substringAfterLast('.').lowercase() else ""
    }

    /** true bila path menunjuk berkas dengan ekstensi yang dikenal (media/arsip/dokumen). */
    fun hasDirectFileExtension(url: String): Boolean = extensionOf(url) in DownloadMime.KNOWN_EXTENSIONS

    /** Nama berkas polos & aman: tanpa folder, karakter aneh jadi '_', tanpa titik di depan, maks 100. null bila kosong. */
    fun sanitizeName(raw: String?): String? {
        if (raw == null) return null
        val base = raw.substringAfterLast('/').substringAfterLast('\\')
        val cleaned = base.replace(UNSAFE, "_").trimStart('.').take(100)
        return cleaned.ifEmpty { null }
    }

    fun fileNameFor(url: String): String =
        sanitizeName(pathOf(url).substringAfterLast('/')) ?: "download.bin"
}
