package com.vails.core.library

import com.vails.contract.ConverterHost
import com.vails.contract.LibraryEvents
import com.vails.contract.MediaAsset
import com.vails.contract.MediaNote
import com.vails.contract.SafeJsonFile
import org.json.JSONObject
import java.io.File

/** Sambungan core untuk Converter: indeks aset, peta dedup (kunci → id aset), dan Notes. */
class ConverterHostImpl(private val dedupFile: File) : ConverterHost {

    @Synchronized private fun load(): SafeJsonFile.Loaded<JSONObject> =
        SafeJsonFile.load(dedupFile, { JSONObject() }, {}) { SafeJsonFile.Parsed(JSONObject(it)) }

    private fun read(): JSONObject = load().value

    @Synchronized override fun findAssetByDedup(dedupKey: String): String? {
        val id = read().optString(dedupKey, "").ifEmpty { return null }
        // Aset yang sudah dihapus tidak dianggap duplikat.
        return if (Library.index.resolve(id) != null) id else null
    }

    override fun recentAssets(limit: Int): List<MediaAsset> = Library.index.all().take(limit).map { it.asset }

    override fun bridgeDir(context: android.content.Context): String? =
        com.vails.core.downloader.DownloadEngine.get(context).settingsStore.load().bridgeDir

    @Synchronized override fun commitAsset(asset: MediaAsset, dedupKey: String) {
        // Percobaan ulang tidak boleh menimpa data pengayaan yang sudah ada.
        if (Library.index.record(asset.id) == null) Library.index.put(AssetRecord(asset, checksumStatus = ChecksumStatus.VERIFIED))
        val loaded = load()
        // Peta yang tidak terbaca tidak ditimpa; aset tetap masuk indeks.
        if (loaded.writable) SafeJsonFile.writeAtomic(dedupFile, loaded.value.put(dedupKey, asset.id).toString())
        LibraryEvents.changed()
    }

    override fun addNote(note: MediaNote) {
        Library.notes.put(note)
        note.targetAssetId?.let { Library.refreshNoteCount(it) }
    }
}
