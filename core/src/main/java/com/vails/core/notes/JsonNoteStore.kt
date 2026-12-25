package com.vails.core.notes

import com.vails.contract.MediaAsset
import com.vails.contract.MediaJson
import com.vails.contract.MediaNote
import com.vails.contract.MediaUrlKey
import com.vails.contract.SafeJsonFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * Penyimpanan catatan: satu berkas JSON {"version":1,"notes":[...],"pins":[noteId,...]} dengan tulis atomik.
 * Ringan & sinkron (dipanggil dari thread kerja, bukan main thread untuk berkas besar).
 */
class JsonNoteStore(private val file: File) {

    private class State(
        val notes: LinkedHashMap<String, MediaNote>,
        val pins: LinkedHashSet<String>,
        var writable: Boolean = true,
    )

    @Synchronized
    fun all(): List<MediaNote> = read().notes.values.sortedByDescending { it.updatedAt }

    @Synchronized
    fun get(noteId: String): MediaNote? = read().notes[noteId]

    @Synchronized
    fun put(note: MediaNote) {
        val s = read()
        s.notes[note.noteId] = note
        write(s)
    }

    @Synchronized
    fun delete(noteId: String): Boolean {
        val s = read()
        val removed = s.notes.remove(noteId) != null
        if (removed) {
            s.pins.remove(noteId)
            write(s)
        }
        return removed
    }

    @Synchronized
    fun forAsset(assetId: String): List<MediaNote> =
        all().filter { it.targetAssetId == assetId }
            .sortedWith(compareBy<MediaNote> { it.timestampMs ?: Long.MAX_VALUE }.thenByDescending { it.updatedAt })

    /** Catatan yang menempel ke URL sumber (dibandingkan lewat [MediaUrlKey]), termasuk draft antrean. */
    @Synchronized
    fun forSource(sourceUrl: String): List<MediaNote> {
        val key = MediaUrlKey.of(sourceUrl) ?: return emptyList()
        return all().filter { MediaUrlKey.of(it.targetSourceUrl) == key }
    }

    @Synchronized
    fun standalone(): List<MediaNote> = all().filter { it.isStandalone }

    @Synchronized
    fun withTag(tag: String): List<MediaNote> {
        val t = tag.trim().lowercase()
        return all().filter { n -> n.tags.any { it.lowercase() == t } }
    }

    @Synchronized
    fun countForAsset(assetId: String): Int = read().notes.values.count { it.targetAssetId == assetId }

    // ---- Draft Queue Link ----------------------------------------------------------------

    /**
     * Dipanggil saat [asset] selesai di-commit: catatan draft (hanya punya URL sumber, belum punya aset)
     * dengan URL yang sama otomatis ditautkan ke asetnya. Mengembalikan jumlah catatan yang ditautkan.
     */
    @Synchronized
    fun linkDraftsToAsset(asset: MediaAsset, now: Long): Int {
        val key = MediaUrlKey.of(asset.sourceUrl) ?: return 0
        val s = read()
        var n = 0
        for ((id, note) in s.notes.toList()) {
            if (note.targetAssetId == null && MediaUrlKey.of(note.targetSourceUrl) == key) {
                s.notes[id] = note.copy(targetAssetId = asset.id, updatedAt = now)
                n++
            }
        }
        if (n > 0) write(s)
        return n
    }

    /** Pindahkan catatan dari aset lama ke aset yang dipakai ulang (hasil dedup "attach note ke file lama"). */
    @Synchronized
    fun reassign(fromAssetId: String, toAssetId: String, now: Long): Int {
        val s = read()
        var n = 0
        for ((id, note) in s.notes.toList()) {
            if (note.targetAssetId == fromAssetId) {
                s.notes[id] = note.copy(targetAssetId = toAssetId, updatedAt = now)
                n++
            }
        }
        if (n > 0) write(s)
        return n
    }

    // ---- Quick dock (pin) ----------------------------------------------------------------

    @Synchronized
    fun pinned(): List<MediaNote> {
        val s = read()
        return s.pins.mapNotNull { s.notes[it] }
    }

    @Synchronized
    fun isPinned(noteId: String): Boolean = noteId in read().pins

    /** Maksimum [MAX_PINS] catatan di dock; yang tertua tergeser. */
    @Synchronized
    fun setPinned(noteId: String, pinned: Boolean) {
        val s = read()
        if (noteId !in s.notes) return
        if (pinned) {
            s.pins.remove(noteId)
            s.pins.add(noteId)
            while (s.pins.size > MAX_PINS) s.pins.remove(s.pins.first())
        } else {
            s.pins.remove(noteId)
        }
        write(s)
    }

    // ---- IO ------------------------------------------------------------------------------

    private fun read(): State {
        val loaded = SafeJsonFile.load(file, { State(LinkedHashMap(), LinkedHashSet()) }, ::write) { text ->
            val root = JSONObject(text)
            val arr = root.getJSONArray("notes")
            val notes = LinkedHashMap<String, MediaNote>()
            val pins = LinkedHashSet<String>()
            var complete = true
            for (i in 0 until arr.length()) {
                val note = try { arr.optJSONObject(i)?.let { MediaJson.noteFrom(it) } } catch (e: Exception) { null }
                if (note == null) complete = false else notes[note.noteId] = note
            }
            root.optJSONArray("pins")?.let { a ->
                for (i in 0 until a.length()) a.optString(i).takeIf { it in notes }?.let { pins.add(it) }
            }
            SafeJsonFile.Parsed(State(notes, pins), complete)
        }
        return loaded.value.also { it.writable = loaded.writable }
    }

    private fun write(s: State) {
        if (!s.writable) throw IOException("${file.name} tidak bisa dibaca/dikarantina; tidak ditimpa")
        val root = JSONObject()
        root.put("version", 1)
        root.put("notes", JSONArray().also { a -> s.notes.values.forEach { a.put(MediaJson.toJson(it)) } })
        root.put("pins", JSONArray(s.pins.toList()))
        SafeJsonFile.writeAtomic(file, root.toString())
    }

    companion object {
        const val MAX_PINS = 8
    }
}
