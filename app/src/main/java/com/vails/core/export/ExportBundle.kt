package com.vails.core.export

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import com.vails.contract.MediaAsset
import com.vails.contract.MediaJson
import com.vails.contract.MediaNote
import com.vails.contract.RedactionOptions
import com.vails.contract.Redactor
import com.vails.contract.TimeFormat
import com.vails.contract.VailsFiles
import com.vails.core.library.AssetRecord
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Export Bundle (1.1.8 part 3): satu .zip berisi `media/<berkas>`, `note.md`, dan `meta.json`.
 * [redact] != null menerapkan Safe Redaction ke salinan keluaran (sumber/handle disamarkan,
 * catatan privat dibuang). Data asli di penyimpanan tidak diubah.
 */
object ExportBundle {

    data class Result(
        val file: File,
        val notesIncluded: Int,
        val privateSkipped: Int,
        val mediaIncluded: Boolean,
    )

    fun build(
        context: Context,
        asset: MediaAsset,
        notes: List<MediaNote>,
        record: AssetRecord?,
        redact: RedactionOptions?,
        includeMedia: Boolean = true,
        now: Long = System.currentTimeMillis(),
        asFolder: Boolean = false,
    ): Result {
        val outAsset = if (redact != null) Redactor.asset(asset, redact) else asset
        val outNotes = ArrayList<MediaNote>()
        var skipped = 0
        for (n in notes) {
            val r = if (redact != null) Redactor.note(n, redact) else n
            if (r == null) skipped++ else outNotes += r
        }

        val dir = VailsFiles.exportDir(context).also { it.mkdirs() }
        if (asFolder) {
            val folder = File(dir, "vails-" + safeName(asset.title) + "-" + now).also { File(it, "media").mkdirs() }
            val mediaName = "media/" + safeName(asset.title) + extensionFor(asset)
            var written = false
            if (includeMedia) {
                val ins = try { context.contentResolver.openInputStream(Uri.parse(asset.uri)) } catch (e: Exception) { null }
                if (ins != null) {
                    ins.use { i -> File(folder, mediaName).outputStream().use { o -> i.copyTo(o) } }
                    written = true
                }
            }
            File(folder, "note.md").writeText(noteMarkdown(outAsset, outNotes, redact != null))
            File(folder, "meta.json").writeText(metaJson(outAsset, outNotes, record, redact, written, mediaName, now).toString(2))
            return Result(folder, outNotes.size, skipped, written)
        }
        val target = File(dir, "vails-" + safeName(asset.title) + "-" + now + ".zip")
        val tmp = File(dir, target.name + ".tmp")
        val mediaName = "media/" + safeName(asset.title) + extensionFor(asset)

        var mediaWritten = false
        ZipOutputStream(tmp.outputStream().buffered()).use { zip ->
            if (includeMedia) {
                val ins = try { context.contentResolver.openInputStream(Uri.parse(asset.uri)) } catch (e: Exception) { null }
                if (ins != null) {
                    zip.putNextEntry(ZipEntry(mediaName))
                    ins.use { it.copyTo(zip) }
                    zip.closeEntry()
                    mediaWritten = true
                }
            }
            zip.putNextEntry(ZipEntry("note.md"))
            zip.write(noteMarkdown(outAsset, outNotes, redact != null).toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            zip.putNextEntry(ZipEntry("meta.json"))
            val meta = metaJson(outAsset, outNotes, record, redact, mediaWritten, mediaName, now)
            zip.write(meta.toString(2).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
        return Result(target, outNotes.size, skipped, mediaWritten)
    }

    /** Murni (tanpa Android): isi note.md. [asset] dan [notes] sudah diredaksi bila perlu. */
    fun noteMarkdown(asset: MediaAsset, notes: List<MediaNote>, redacted: Boolean): String = buildString {
        appendLine("# ${asset.title}")
        appendLine()
        appendLine("- Jenis: ${asset.kind.label} (${asset.mimeType})")
        if (asset.sourceUrl != null) appendLine("- Sumber: ${asset.sourceUrl}")
        asset.providerUsed?.let { appendLine("- Provider: $it") }
        asset.sha256?.let { appendLine("- SHA-256: $it") }
        if (asset.durationMs > 0) appendLine("- Durasi: ${TimeFormat.clock(asset.durationMs)}")
        if (redacted) appendLine("- _Diredaksi: sumber/handle disembunyikan, catatan privat dibuang_")
        if (asset.caption.isNotBlank()) {
            appendLine()
            appendLine("> " + asset.caption.replace("\n", "\n> "))
        }
        appendLine()
        if (notes.isEmpty()) {
            appendLine("_Belum ada catatan._")
        }
        for (n in notes.sortedWith(compareBy<MediaNote> { it.timestampMs ?: Long.MAX_VALUE }.thenBy { it.updatedAt })) {
            val stamp = n.timestampMs?.let { " @ ${TimeFormat.clock(it)}" } ?: ""
            appendLine("## ${n.title.ifBlank { "Catatan" }}$stamp")
            if (n.tags.isNotEmpty()) appendLine("Tag: " + n.tags.joinToString(" ") { "#" + it.trim().removePrefix("#") })
            appendLine()
            if (n.bodyMd.isNotBlank()) appendLine(n.bodyMd.trimEnd())
            appendLine()
        }
    }

    private fun metaJson(
        asset: MediaAsset,
        notes: List<MediaNote>,
        record: AssetRecord?,
        redact: RedactionOptions?,
        mediaIncluded: Boolean,
        mediaName: String,
        now: Long,
    ): JSONObject {
        val a = MediaJson.toJson(asset)
        a.remove("uri") // content:// internal tidak ikut diekspor
        a.put("file", if (mediaIncluded) mediaName else JSONObject.NULL)
        val root = JSONObject()
        root.put("format", 1)
        root.put("exportedAt", now)
        root.put("redacted", redact != null)
        root.put("asset", a)
        record?.let {
            val creator = it.creator?.let { c -> if (redact != null) Redactor.text(c, redact) else c }
            if (creator != null) root.put("creator", creator)
            root.put("checksumStatus", it.checksumStatus.name)
        }
        root.put("notes", JSONArray().also { arr ->
            notes.forEach { n -> arr.put(MediaJson.toJson(n).also { o -> o.remove("targetAssetId") }) }
        })
        return root
    }

    private fun safeName(title: String): String {
        val s = title.replace(Regex("[^A-Za-z0-9._-]+"), "_").trim('_', '.')
        return (if (s.isEmpty()) "media" else s).take(60)
    }

    private fun extensionFor(asset: MediaAsset): String {
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(asset.mimeType)
        return if (ext.isNullOrEmpty()) "" else ".$ext"
    }
}
