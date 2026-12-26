package com.vails.core.notes.ui

import android.app.Activity
import com.vails.core.ui.VailsDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.vails.contract.AssetKind
import com.vails.contract.MediaNote
import com.vails.contract.ModuleRouter
import com.vails.contract.RedactionOptions
import com.vails.contract.Redactor
import com.vails.contract.TimeFormat
import com.vails.contract.VailsFiles
import com.vails.core.RouterPrefs
import com.vails.core.diag.DiagLog
import com.vails.core.export.ExportBundle
import com.vails.core.library.Library
import com.vails.core.notes.Backlink
import com.vails.core.notes.NoteGraph
import com.vails.core.notes.NoteTemplate
import com.vails.core.notes.NoteTemplates
import com.vails.core.R
import com.vails.core.theme.ThemeManager
import com.vails.core.ui.Icons
import com.vails.core.ui.Ui
import com.vails.core.viewer.GestureZonePrefs
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Laci Catatan (1.1.8 part 3). Tiga cakupan, ditentukan Intent:
 *  - [EXTRA_ASSET_ID]   : catatan yang menempel ke satu aset (bookmark waktu => lompat ke Viewer),
 *  - [EXTRA_SOURCE_URL] : catatan draft untuk URL yang masih di antrean (otomatis tertaut saat aset jadi),
 *  - tanpa extra         : semua catatan (termasuk yang berdiri sendiri).
 * Memanggil Viewer hanya lewat [ModuleRouter]. Warna/font dari ThemeManager (ikut hot-preview).
 */
class NotesScreen : Activity() {
    override fun attachBaseContext(base: android.content.Context) =
        super.attachBaseContext(com.vails.core.ui.AppTools.scaled(base))


    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var router: ModuleRouter
    private lateinit var outer: LinearLayout
    private lateinit var subtitle: TextView
    private lateinit var redactChip: TextView
    private lateinit var dockRow: LinearLayout
    private lateinit var dockScroll: HorizontalScrollView
    private lateinit var listBox: LinearLayout

    private var assetId: String? = null
    private var sourceUrl: String? = null

    private fun dp(v: Int) = Ui.dp(this, v)
    private fun toast(m: String) = com.vails.core.ui.VailsToast.show(this, m)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Catatan"
        assetId = intent.getStringExtra(EXTRA_ASSET_ID)
        sourceUrl = intent.getStringExtra(EXTRA_SOURCE_URL)
        router = ModuleRouter(this, RouterPrefs.load(this))
        buildUi()
        ThemeManager.bind(this, outer) { refresh() }
    }

    override fun onDestroy() {
        super.onDestroy()
        worker.shutdown()
    }

    // ------------------------------------------------------------------------------------ UI

    private fun buildUi() {
        outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            tag = "vt:window"
            setPadding(dp(16), dp(16), dp(16), dp(8))
        }
        outer.addView(TextView(this).apply {
            text = "Catatan"
            textSize = 24f
            tag = "vt:text vt:font.display"
        })
        subtitle = TextView(this).apply {
            textSize = 13f
            tag = "vt:text.muted"
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, 0, 0, dp(8))
        }
        outer.addView(subtitle)

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(chipView("+ Catatan") { editNote(blankNote(), isNew = true) })
        actions.addView(chipView("Template") { pickTemplate() })
        actions.addView(chipView("Ekspor .zip") { exportBundle(false) })
        actions.addView(chipView("Ekspor folder") { exportBundle(true) })
        redactChip = chipView("Redaksi") {
            GestureZonePrefs.setRedact(this, !GestureZonePrefs.redact(this))
            refresh()
        }
        actions.addView(redactChip)
        outer.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(actions)
        })

        dockRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        dockScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, dp(8), 0, 0)
            addView(dockRow)
        }
        outer.addView(dockScroll)

        listBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(12), 0, dp(24))
        }
        outer.addView(
            ScrollView(this).apply { addView(listBox) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        setContentView(outer)
    }

    private fun chipView(label: CharSequence, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 13f
        gravity = Gravity.CENTER
        tag = "vt:chip"
        isClickable = true
        isFocusable = true
        setPadding(dp(14), dp(8), dp(14), dp(8))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { marginEnd = dp(8) }
        setOnClickListener { onClick() }
        ThemeManager.current.apply(this)
    }

    // ------------------------------------------------------------------------------------ data & render

    private class Snapshot(val notes: List<MediaNote>, val pinned: List<MediaNote>, val subtitle: String)

    private fun refresh() {
        val aid = assetId
        val src = sourceUrl
        val redact = GestureZonePrefs.redact(this)
        worker.execute {
            val notes = when {
                aid != null -> Library.notes.forAsset(aid)
                src != null -> Library.notes.forSource(src)
                else -> Library.notes.all()
            }
            val sub = when {
                aid != null -> Library.index.resolve(aid)?.title ?: "Aset"
                src != null -> if (redact) Redactor.URL_MASK else src
                else -> "Semua catatan"
            }
            val snap = Snapshot(notes, Library.notes.pinned(), sub)
            runOnUiThread { if (!isDestroyed) render(snap, redact) }
        }
    }

    private fun render(s: Snapshot, redact: Boolean) {
        subtitle.text = s.subtitle + if (assetId == null && sourceUrl != null) " · draft antrean" else ""
        subtitle.setTextColor(ThemeManager.accentFor("notes")) // Per-Module Accent Override
        redactChip.text = if (redact) "Redaksi: Aktif" else "Redaksi: Mati"

        dockRow.removeAllViews()
        s.pinned.forEach { n ->
            val chip = chipView("") { editNote(n, isNew = false) }
            chip.text = Icons.withPrefix(chip, R.drawable.ic_pin, n.title.ifBlank { "Catatan" }.take(18), ThemeManager.current.colors.accent)
            dockRow.addView(chip)
        }
        dockScroll.visibility = if (s.pinned.isEmpty()) View.GONE else View.VISIBLE

        listBox.removeAllViews()
        if (s.notes.isEmpty()) {
            listBox.addView(TextView(this).apply {
                text = "Belum ada catatan. Ketuk “+ Catatan” atau pilih Template."
                tag = "vt:text.muted"
                ThemeManager.current.apply(this)
            })
            return
        }
        s.notes.forEach { listBox.addView(card(it, redact)) }
    }

    private fun card(n: MediaNote, redact: Boolean): View {
        val t = ThemeManager.current
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = t.card(16f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(10) }
            setOnClickListener { editNote(n, isNew = false) }
        }
        val hidden = redact && n.isPrivate
        box.addView(TextView(this).apply {
            val label = if (hidden) "(catatan privat)" else n.title.ifBlank { "(tanpa judul)" }
            textSize = 16f
            tag = "vt:text vt:font.display"
            ThemeManager.current.apply(this)
            text = if (n.isPrivate) Icons.withPrefix(this, R.drawable.ic_lock, label, t.colors.muted) else label
        })
        val aid = n.targetAssetId
        val ts = n.timestampMs
        if (aid != null && ts != null) {
            val chip = chipView("") { Ui.report(this, router.openAsset(aid, ts)) }
            chip.text = Icons.withPrefix(chip, R.drawable.ic_play, TimeFormat.clock(ts), ThemeManager.current.colors.accent)
            box.addView(chip)
        }
        if (n.tags.isNotEmpty() && !hidden) {
            box.addView(TextView(this).apply {
                text = n.tags.joinToString(" ") { "#" + it.trim().removePrefix("#") }
                textSize = 12f
                tag = "vt:text.muted"
            })
        }
        if (!hidden && n.bodyMd.isNotBlank()) {
            box.addView(TextView(this).apply {
                text = if (redact) Redactor.text(n.bodyMd, RedactionOptions()) else n.bodyMd
                textSize = 14f
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(4), 0, dp(4))
            })
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(6), 0, 0) }
        val pinned = Library.notes.isPinned(n.noteId)
        row.addView(chipView(if (pinned) "Lepas pin" else "Pin") {
            worker.execute { Library.notes.setPinned(n.noteId, !pinned); runOnUiThread { refresh() } }
        })
        row.addView(chipView("Terkait") { showRelated(n) })
        row.addView(chipView("Hapus") { confirmDelete(n) })
        box.addView(row)
        t.apply(box)
        return box
    }

    // ------------------------------------------------------------------------------------ edit

    private fun blankNote(): MediaNote = MediaNote(
        noteId = newId(),
        targetAssetId = assetId,
        targetSourceUrl = if (assetId == null) sourceUrl else null,
        updatedAt = System.currentTimeMillis(),
    )

    private fun newId() = "n-" + UUID.randomUUID().toString().take(8)

    private fun pickTemplate() {
        val list = NoteTemplates.all
        VailsDialog.Builder(this)
            .setTitle("Template catatan")
            .setItems(list.map { it.label }.toTypedArray()) { _, i -> fromTemplate(list[i]) }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun fromTemplate(t: NoteTemplate) {
        val n = NoteTemplates.create(
            template = t,
            noteId = newId(),
            now = System.currentTimeMillis(),
            assetId = assetId,
            sourceUrl = if (assetId == null) sourceUrl else null,
        )
        editNote(n, isNew = true)
    }

    private fun editNote(n: MediaNote, isNew: Boolean) {
        val asset = n.targetAssetId?.let { Library.index.resolve(it) }
        val timed = asset != null && asset.kind != AssetKind.PHOTO

        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        val etTitle = EditText(this).apply { hint = "Judul"; setText(n.title); setSingleLine() }
        val etBody = EditText(this).apply {
            hint = "Isi (Markdown)"; setText(n.bodyMd); minLines = 6; gravity = Gravity.TOP
        }
        val etTags = EditText(this).apply { hint = "Tag, pisahkan dengan koma"; setText(n.tags.joinToString(", ")); setSingleLine() }
        val etTime = EditText(this).apply {
            hint = "Waktu mm:ss (opsional)"
            setText(n.timestampMs?.let { TimeFormat.clock(it) }.orEmpty())
            setSingleLine()
        }
        val cbPrivate = CheckBox(this).apply { text = "Privat (disembunyikan saat redaksi)"; isChecked = n.isPrivate }
        box.addView(etTitle)
        box.addView(etBody)
        box.addView(etTags)
        if (timed) box.addView(etTime)
        box.addView(cbPrivate)

        VailsDialog.Builder(this)
            .setTitle(if (isNew) "Catatan baru" else "Edit catatan")
            .setView(ScrollView(this).apply { addView(box) })
            .setNegativeButton("Batal", null)
            .setPositiveButton("Simpan") { _, _ ->
                val ts = if (timed) parseClock(etTime.text.toString()) else n.timestampMs
                if (timed && etTime.text.isNotBlank() && ts == null) {
                    toast("Format waktu tidak valid (mis. 00:42)")
                    return@setPositiveButton
                }
                val updated = n.copy(
                    title = etTitle.text.toString().trim(),
                    bodyMd = etBody.text.toString().trimEnd(),
                    tags = etTags.text.toString().split(',').map { it.trim().removePrefix("#") }.filter { it.isNotEmpty() },
                    timestampMs = ts,
                    isPrivate = cbPrivate.isChecked,
                    updatedAt = System.currentTimeMillis(),
                )
                worker.execute {
                    Library.notes.put(updated)
                    updated.targetAssetId?.let { Library.refreshNoteCount(it) }
                    runOnUiThread { toast("Catatan tersimpan"); refresh() }
                }
            }
            .show()
    }

    /** "mm:ss" atau "h:mm:ss" -> ms; null bila kosong/tidak valid. */
    private fun parseClock(text: String): Long? {
        val t = text.trim()
        if (t.isEmpty()) return null
        val parts = t.split(':').map { it.trim().toLongOrNull() ?: return null }
        if (parts.any { it < 0 }) return null
        return when (parts.size) {
            2 -> (parts[0] * 60 + parts[1]) * 1000
            3 -> ((parts[0] * 60 + parts[1]) * 60 + parts[2]) * 1000
            else -> null
        }
    }

    private fun confirmDelete(n: MediaNote) {
        VailsDialog.Builder(this)
            .setTitle("Hapus catatan?")
            .setMessage(n.title.ifBlank { "Catatan" })
            .setNegativeButton("Batal", null)
            .setPositiveButton("Hapus") { _, _ ->
                worker.execute {
                    Library.notes.delete(n.noteId)
                    n.targetAssetId?.let { Library.refreshNoteCount(it) }
                    runOnUiThread { refresh() }
                }
            }
            .show()
    }

    // ------------------------------------------------------------------------------------ backlinks

    private fun showRelated(n: MediaNote) {
        worker.execute {
            val rel: List<Backlink> = NoteGraph.related(
                source = n,
                all = Library.notes.all(),
                urlOf = { x -> x.targetSourceUrl ?: x.targetAssetId?.let { id -> Library.index.resolve(id)?.sourceUrl } },
                creatorOf = { x -> x.targetAssetId?.let { id -> Library.index.record(id)?.creator } },
            )
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (rel.isEmpty()) {
                    toast("Tidak ada catatan terkait (URL, tag, atau kreator yang sama)")
                    return@runOnUiThread
                }
                val labels = rel.map { b ->
                    val why = b.reasons.joinToString(", ") {
                        when (it) {
                            Backlink.Reason.SAME_URL -> "URL sama"
                            Backlink.Reason.SAME_TAG -> "tag sama"
                            Backlink.Reason.SAME_CREATOR -> "kreator sama"
                        }
                    }
                    b.note.title.ifBlank { "Catatan" } + " · " + why
                }.toTypedArray()
                VailsDialog.Builder(this)
                    .setTitle("Terkait")
                    .setItems(labels) { _, i -> editNote(rel[i].note, isNew = false) }
                    .setNegativeButton("Tutup", null)
                    .show()
            }
        }
    }

    // ------------------------------------------------------------------------------------ export

    private fun exportBundle(asFolder: Boolean) {
        val id = assetId
        if (id == null) {
            toast("Ekspor tersedia dari catatan sebuah aset (buka lewat Viewer)")
            return
        }
        val redact = GestureZonePrefs.redact(this)
        toast("Menyiapkan bundle…")
        worker.execute {
            try {
                val asset = Library.index.resolve(id) ?: throw IllegalStateException("Aset tidak ditemukan")
                val res = ExportBundle.build(
                    context = this,
                    asset = asset,
                    notes = Library.notes.forAsset(id),
                    record = Library.index.record(id),
                    redact = if (redact) RedactionOptions() else null,
                    asFolder = asFolder,
                )
                if (asFolder) {
                    runOnUiThread { toast("Folder bundle: ${res.file.name} (di folder Export aplikasi)") }
                    return@execute
                }
                val uri = VailsFiles.uriFor(this, res.file)
                DiagLog.add("export", "bundle ${res.file.name} notes=${res.notesIncluded} privateSkipped=${res.privateSkipped} media=${res.mediaIncluded}")
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    val note = buildString {
                        append("Bundle: ${res.notesIncluded} catatan")
                        if (res.privateSkipped > 0) append(", ${res.privateSkipped} privat dilewati")
                        if (!res.mediaIncluded) append(", media tidak ikut")
                    }
                    toast(note)
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "application/zip"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    try {
                        startActivity(Intent.createChooser(send, "Bagikan bundle").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    } catch (e: ActivityNotFoundException) {
                        toast("Tidak ada aplikasi untuk berbagi. Bundle: ${res.file.name}")
                    }
                }
            } catch (e: Exception) {
                DiagLog.add("export", "gagal: ${e.javaClass.simpleName}: ${e.message}")
                runOnUiThread { toast("Ekspor gagal: ${e.message}") }
            }
        }
    }

    companion object {
        const val EXTRA_ASSET_ID = "com.vails.extra.NOTES_ASSET_ID"
        const val EXTRA_SOURCE_URL = "com.vails.extra.NOTES_SOURCE_URL"

        fun intentFor(context: Context, assetId: String? = null, sourceUrl: String? = null): Intent =
            Intent(context, NotesScreen::class.java).apply {
                assetId?.let { putExtra(EXTRA_ASSET_ID, it) }
                sourceUrl?.let { putExtra(EXTRA_SOURCE_URL, it) }
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
    }
}
