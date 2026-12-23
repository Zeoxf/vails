package com.vails.core.album

import android.content.Context
import android.net.Uri
import com.vails.core.library.Library
import java.io.FileNotFoundException

/** Sumber data tunggal: indeks internal Vails. Tidak pernah membaca galeri HP. Panggil di thread kerja. */
object AlbumRepository {
    private fun prefs(c: Context) = c.getSharedPreferences("vails_album", Context.MODE_PRIVATE)

    fun pins(c: Context): Set<String> = prefs(c).getStringSet("pins", emptySet()).orEmpty().toSet()

    fun setPinned(c: Context, ids: Collection<String>, pinned: Boolean) {
        val next = if (pinned) pins(c) + ids else pins(c) - ids.toSet()
        prefs(c).edit().putStringSet("pins", next).apply()
    }

    fun mode(c: Context): ViewMode =
        ViewMode.values().firstOrNull { it.name == prefs(c).getString("mode", null) } ?: ViewMode.GRID3

    fun setMode(c: Context, m: ViewMode) = prefs(c).edit().putString("mode", m.name).apply()

    fun load(c: Context, redacted: Boolean): List<AlbumItem> {
        val pins = pins(c)
        val notes = Library.notes.all().groupBy { it.targetAssetId }
        return Library.index.all().filterNot { Library.trash.contains(it.asset.id) }.map { r ->
            val id = r.asset.id
            val mine = notes[id].orEmpty()
            AlbumItem(
                asset = r.asset,
                noteCount = mine.size,
                markCount = Library.bookmarks.forAsset(id).size,
                pinned = id in pins,
                missing = isMissing(c, r.asset.uri),
                noteText = mine.filterNot { redacted && it.isPrivate }
                    .joinToString(" ") { "${it.title} ${it.bodyMd} ${it.tags.joinToString(" ")}" },
            )
        }
    }

    /** Hanya "tidak ditemukan" yang dianggap hilang; galat izin sementara tidak. */
    private fun isMissing(c: Context, uri: String): Boolean = try {
        c.contentResolver.openAssetFileDescriptor(Uri.parse(uri), "r")?.close()
        false
    } catch (e: FileNotFoundException) {
        true
    } catch (e: Exception) {
        false
    }
}
