package com.vails.core.notes

import com.vails.contract.MediaNote
import com.vails.contract.TimeFormat

data class NoteTemplate(val id: String, val label: String, val defaultTags: List<String>, val body: String)

/** Template catatan bawaan (Markdown). Kerangka saja; isinya diisi pengguna. */
object NoteTemplates {
    val EDIT_IDEA = NoteTemplate(
        "edit-idea", "Edit Idea", listOf("edit"),
        "## Ide edit\n- Momen / detik:\n- Efek atau transisi:\n- Musik / suara:\n\n## Catatan\n",
    )
    val CAPTION_DRAFT = NoteTemplate(
        "caption-draft", "Caption Draft", listOf("caption"),
        "## Caption\n\n## Alternatif\n1. \n2. \n\n## Tagar\n",
    )
    val SOURCE_AUDIT = NoteTemplate(
        "source-audit", "Source Audit", listOf("source"),
        "## Sumber\n- Pembuat:\n- Tautan asli:\n- Tanggal unggah:\n\n## Izin & lisensi\n- [ ] Izin pemakaian jelas\n- [ ] Kredit dicantumkan\n\n## Verifikasi\n",
    )
    val REFERENCE_BREAKDOWN = NoteTemplate(
        "reference-breakdown", "Reference Breakdown", listOf("reference"),
        "## Struktur\n| Waktu | Adegan | Catatan |\n|---|---|---|\n|  |  |  |\n\n## Yang bisa dipelajari\n",
    )

    val all: List<NoteTemplate> = listOf(EDIT_IDEA, CAPTION_DRAFT, SOURCE_AUDIT, REFERENCE_BREAKDOWN)

    fun find(id: String?): NoteTemplate? = all.firstOrNull { it.id == id }

    /** Catatan baru dari template. [timestampMs] != null menambahkan penanda waktu ke judul. */
    fun create(
        template: NoteTemplate,
        noteId: String,
        now: Long,
        assetId: String? = null,
        sourceUrl: String? = null,
        timestampMs: Long? = null,
    ): MediaNote {
        val stamp = timestampMs?.let { " @ ${TimeFormat.clock(it)}" } ?: ""
        return MediaNote(
            noteId = noteId,
            targetAssetId = assetId,
            targetSourceUrl = sourceUrl,
            title = template.label + stamp,
            bodyMd = template.body,
            tags = template.defaultTags,
            templateId = template.id,
            timestampMs = timestampMs,
            updatedAt = now,
        )
    }
}
