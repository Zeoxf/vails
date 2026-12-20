package com.vails.core.notes

import com.vails.contract.MediaNote
import com.vails.contract.MediaUrlKey

/** Catatan lain yang berkaitan dengan catatan sumber, beserta alasannya. */
data class Backlink(val note: MediaNote, val reasons: Set<Reason>) {
    enum class Reason { SAME_URL, SAME_TAG, SAME_CREATOR }
}

/**
 * Backlinks & graf ringkas: hubungan murni dihitung dari data (tanpa indeks tambahan).
 * [urlOf] memberi URL sumber efektif catatan (URL sendiri atau URL aset tertaut);
 * [creatorOf] memberi nama pembuat dari sidecar aset (boleh null).
 */
object NoteGraph {
    fun related(
        source: MediaNote,
        all: List<MediaNote>,
        urlOf: (MediaNote) -> String?,
        creatorOf: (MediaNote) -> String?,
        limit: Int = 20,
    ): List<Backlink> {
        val srcUrl = MediaUrlKey.of(urlOf(source))
        val srcCreator = creatorOf(source)?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val srcTags = source.tags.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()

        return all.asSequence()
            .filter { it.noteId != source.noteId }
            .mapNotNull { other ->
                val reasons = LinkedHashSet<Backlink.Reason>()
                if (srcUrl != null && MediaUrlKey.of(urlOf(other)) == srcUrl) reasons += Backlink.Reason.SAME_URL
                if (srcTags.isNotEmpty() && other.tags.any { it.trim().lowercase() in srcTags }) reasons += Backlink.Reason.SAME_TAG
                val c = creatorOf(other)?.trim()?.lowercase()
                if (srcCreator != null && c == srcCreator) reasons += Backlink.Reason.SAME_CREATOR
                if (reasons.isEmpty()) null else Backlink(other, reasons)
            }
            .sortedWith(compareByDescending<Backlink> { it.reasons.size }.thenByDescending { it.note.updatedAt })
            .take(limit)
            .toList()
    }
}
