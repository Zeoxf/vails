package com.vails.contract

/**
 * Pintu Converter ke Library/Notes milik core. Core memasangnya sekali saat start;
 * Converter tidak pernah mengimpor kelas internal core.
 */
interface ConverterHost {
    /** Aset Library (Album, Downloader, hasil konversi), terbaru dulu. */
    fun recentAssets(limit: Int): List<MediaAsset>

    /** Folder Bridge pilihan pengguna di Settings (null = bawaan). */
    fun bridgeDir(context: android.content.Context): String?

    /** Id aset yang sudah memakai [dedupKey], atau null. */
    fun findAssetByDedup(dedupKey: String): String?

    /** Daftarkan hasil ke AssetIndex/Library. Dipanggil setelah berkas final ada di disk. */
    fun commitAsset(asset: MediaAsset, dedupKey: String)

    /** Tambahkan catatan (backlink) ke Notes. */
    fun addNote(note: MediaNote)
}

object ConverterHostRegistry {
    @Volatile var host: ConverterHost? = null
}
