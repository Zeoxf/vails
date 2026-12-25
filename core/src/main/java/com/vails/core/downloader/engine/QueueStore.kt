package com.vails.core.downloader.engine

import com.vails.core.downloader.DownloadDraft
import com.vails.core.downloader.DownloadEntry

sealed class AddResult {
    data class Added(val entry: DownloadEntry) : AddResult()
    /** URL yang sama masih aktif di antrean (antre/berjalan/dijeda/verifikasi). */
    data class Duplicate(val entry: DownloadEntry) : AddResult()
    data class Invalid(val reason: String) : AddResult()
    object Full : AddResult()
}

/**
 * Penyimpanan antrean persisten. Implementasi harus aman dipanggil dari banyak thread, dan
 * [Listener] dipanggil di luar kunci internal (boleh di thread mana pun; UI memindahkannya ke main).
 */
interface QueueStore {
    fun interface Listener {
        fun onChanged(entries: List<DownloadEntry>)
    }

    fun list(): List<DownloadEntry>
    fun get(id: String): DownloadEntry?
    fun add(draft: DownloadDraft): AddResult

    /**
     * Ubah satu entri secara atomik. [persist] = false untuk pembaruan sering (progres): hanya memori +
     * notifikasi, tidak menulis berkas. Mengembalikan entri baru, atau null bila id tidak ada.
     */
    fun update(id: String, persist: Boolean = true, transform: (DownloadEntry) -> DownloadEntry): DownloadEntry?

    fun remove(id: String): DownloadEntry?

    /** Hapus semua entri terminal (selesai/gagal/batal). Mengembalikan entri yang dihapus. */
    fun removeFinished(): List<DownloadEntry>

    /** Setelah proses mati: RUNNING/VERIFYING -> QUEUED (berkas .part tetap, dilanjutkan dengan Range). */
    fun recoverInterrupted(pause: Boolean = false): Int

    /** true bila berkas antrean rusak/tak terbaca, sehingga daftar mungkin tidak lengkap. */
    val degraded: Boolean get() = false

    fun addListener(listener: Listener): () -> Unit
}
