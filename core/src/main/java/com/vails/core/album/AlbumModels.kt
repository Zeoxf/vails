package com.vails.core.album

import com.vails.contract.AssetKind
import com.vails.contract.MediaAsset

enum class Shelf(val label: String) {
    ALL("Semua"), TIKTOK("TikTok"), INSTAGRAM("Instagram"), PINTEREST("Pinterest"),
    AUDIO("Audio"), CAPTURES("Captures"), NOTED("Ada Catatan"), PINNED("Di-pin"), VIDEO("Video"), PHOTO("Foto")
}

enum class ViewMode(val label: String) { GRID2("Grid 2"), GRID3("Grid 3"), GRID4("Grid 4"), GRID5("Grid 5"), GRID6("Grid 6"), LIST("List"), TABLE("Tabel");
    /** Jumlah kolom yang diminta; List/Tabel selalu 1. */
    val columns get() = if (ordinal <= GRID6.ordinal) ordinal + 2 else 1
}

data class AlbumItem(
    val asset: MediaAsset,
    val noteCount: Int,
    val markCount: Int,
    val pinned: Boolean,
    val missing: Boolean,
    val noteText: String,
) {
    private val origin = "${asset.providerUsed.orEmpty()} ${asset.sourceUrl.orEmpty()}".lowercase()

    fun on(s: Shelf): Boolean = when (s) {
        Shelf.ALL -> true
        Shelf.TIKTOK -> "tiktok" in origin
        Shelf.INSTAGRAM -> "instagram" in origin
        Shelf.PINTEREST -> "pinterest" in origin || "pin.it/" in origin
        Shelf.AUDIO -> asset.kind == AssetKind.AUDIO
        // Capture & snapshot dibuat lokal: foto tanpa prefix unduhan.
        Shelf.CAPTURES -> asset.kind == AssetKind.PHOTO && !asset.id.startsWith("dl-")
        Shelf.NOTED -> noteCount > 0
        Shelf.PINNED -> pinned
        Shelf.VIDEO -> asset.kind == AssetKind.VIDEO
        Shelf.PHOTO -> asset.kind == AssetKind.PHOTO
    }

    /** Semua kata harus cocok. Saat redaksi aktif, URL sumber tidak ikut dicari. */
    fun matches(query: String, redacted: Boolean): Boolean {
        val hay = listOf(
            asset.title, asset.caption, asset.providerUsed.orEmpty(), noteText,
            if (redacted) "" else asset.sourceUrl.orEmpty(),
        ).joinToString(" ").lowercase()
        return query.lowercase().split(' ').filter { it.isNotBlank() }.all { it in hay }
    }
}
