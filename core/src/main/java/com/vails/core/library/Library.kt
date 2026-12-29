package com.vails.core.library

import android.app.Application
import com.vails.contract.ModuleRouter
import com.vails.contract.VailsFiles
import com.vails.core.notes.JsonNoteStore
import java.io.File

/** Pemegang tunggal indeks pustaka & catatan. Panggil [init] sekali dari Application.onCreate. */
object Library {
    lateinit var index: JsonAssetIndex
        private set
    lateinit var notes: JsonNoteStore
        private set
    lateinit var bookmarks: JsonBookmarkStore
        private set

    lateinit var trash: TrashStore
        private set

    /** Aman dipanggil ulang: tidak memasang objek atau resolver dua kali. */
    fun init(app: Application) {
        if (::trash.isInitialized) return
        val dir = VailsFiles.libraryDir(app).also { it.mkdirs() }
        index = JsonAssetIndex(File(dir, "media_index.json"))
        notes = JsonNoteStore(File(dir, "notes.json"))
        bookmarks = JsonBookmarkStore(File(dir, "bookmarks.json"))
        trash = TrashStore(File(dir, "trash.json"))
        TrashDialog.track(app)
        ModuleRouter.defaultAssetResolver = index
        ModuleRouter.defaultAssetSink = com.vails.contract.AssetSink { index.put(AssetRecord(it)) }
        com.vails.contract.ConverterHostRegistry.host = ConverterHostImpl(File(dir, "converter_dedup.json"))
    }

    /** Segarkan jumlah catatan di sidecar untuk satu aset (panggil setelah tambah/hapus catatan). */
    fun refreshNoteCount(assetId: String) = index.setNoteCount(assetId, notes.countForAsset(assetId))
}
