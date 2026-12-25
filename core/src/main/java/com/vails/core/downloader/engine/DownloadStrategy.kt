package com.vails.core.downloader.engine

import com.vails.core.downloader.CancelToken
import com.vails.core.downloader.DownloadEntry
import com.vails.core.downloader.DownloadStatus
import com.vails.core.downloader.FetchedFile
import com.vails.core.downloader.ProgressSink
import com.vails.core.downloader.exec.PartFile

/** Hasil tahap "ambil data" sebuah strategi. Berkas hasil selalu ada di [FetchContext.part]. */
sealed class FetchOutcome {
    /** Berkas .part lengkap; [file] diperiksa dan di-commit oleh Finalizer (exec). */
    data class Fetched(val file: FetchedFile = FetchedFile()) : FetchOutcome()

    /** Gagal sementara (jaringan, 5xx, 429). Scheduler menjadwalkan ulang dengan backoff. */
    data class Retry(val message: String, val retryAfterMs: Long? = null) : FetchOutcome()

    /** Gagal permanen (4xx, URL ditolak, manifest rusak). Tidak diulang otomatis. */
    data class Fatal(val message: String) : FetchOutcome()

    /** [CancelToken] dibatalkan (jeda/batal/mati). Alasan ada di token. */
    object Interrupted : FetchOutcome()
}

/** Bekal yang diberikan Scheduler ke strategi. */
class FetchContext(
    val part: PartFile,
    val token: CancelToken,
    val progress: ProgressSink,
    /** Simpan/hapus id job eksternal pada entri (dipakai TermuxBridgeJob agar bisa dilanjutkan). */
    val setExternalId: (String?) -> Unit,
    /** Catat provider terpilih pada entri (agar percobaan berikutnya konsisten). */
    val setProvider: (String?) -> Unit = {},
    /** Catat jejak tahap (log ringkas) dan URL media hasil resolve pada entri. */
    val setTrace: (log: String?, resolvedUrl: String?) -> Unit = { _, _ -> },
    /** Ganti fase tampilan antara RESOLVING <-> RUNNING. Diabaikan bila item sudah dijeda/dibatalkan. */
    val setPhase: (DownloadStatus) -> Unit = {},
    /** Antrekan berkas tambahan (foto slideshow 2..N) sebagai item baru. Tidak pernah melempar. */
    val enqueueExtra: (List<String>) -> Unit = {},
    /** Simpan metadata postingan (judul, caption, penulis) pada entri. */
    val setMeta: (title: String?, caption: String?, author: String?) -> Unit = { _, _, _ -> },
)

/** Satu cara mengambil data. Implementasi tidak boleh menyentuh UI maupun antrean. */
interface DownloadStrategy {
    val id: String
    val label: String

    /** true bila strategi ini cocok untuk [entry]. Dipanggil di thread pekerja. */
    fun accepts(entry: DownloadEntry): Boolean

    fun fetch(entry: DownloadEntry, ctx: FetchContext): FetchOutcome

    /** Bersihkan sumber daya eksternal saat entri dibatalkan/dihapus/gagal permanen. */
    fun discard(entry: DownloadEntry) {}
}

/** Daftar strategi berurutan: yang pertama [DownloadStrategy.accepts] menang; yang terakhir = cadangan. */
class StrategyRegistry(strategies: List<DownloadStrategy>) {
    private val list = strategies.toList()

    init {
        require(list.isNotEmpty()) { "Registry butuh minimal satu strategi" }
        require(list.map { it.id }.toSet().size == list.size) { "id strategi harus unik" }
    }

    fun all(): List<DownloadStrategy> = list

    fun byId(id: String?): DownloadStrategy? = list.firstOrNull { it.id == id }

    /** Strategi yang sudah tercatat di entri (konsisten antar-percobaan), lalu urutan prioritas, lalu cadangan. */
    fun resolve(entry: DownloadEntry): DownloadStrategy =
        byId(entry.strategy) ?: list.firstOrNull { it.accepts(entry) } ?: list.last()
}
