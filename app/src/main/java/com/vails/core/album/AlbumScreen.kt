package com.vails.core.album

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.GridView
import android.widget.LinearLayout
import android.widget.TextView
import com.vails.contract.AssetKind
import com.vails.contract.ModuleRouter
import com.vails.contract.RedactionOptions
import com.vails.core.R
import com.vails.core.RouterPrefs
import com.vails.core.downloader.DownloadEngine
import com.vails.core.export.ExportBundle
import com.vails.core.library.AssetFiles
import com.vails.core.library.Library
import com.vails.core.library.ViewerQueue
import com.vails.core.theme.ThemeManager
import com.vails.core.ui.Redaction
import com.vails.core.ui.Ui
import com.vails.core.ui.VailsDialog
import com.vails.core.ui.VailsInputSheet
import com.vails.core.ui.VailsSheet
import com.vails.core.ui.VailsToast
import java.util.concurrent.Executors

/** Beranda Album: hanya aset milik Vails. */
class AlbumScreen : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val selected = LinkedHashSet<String>()
    private var all: List<AlbumItem> = emptyList()
    private var shelf = Shelf.ALL
    private var query = ""
    private var relinkId: String? = null
    private lateinit var grid: GridView
    private lateinit var adapter: AlbumAdapter
    private val shelfViews = LinkedHashMap<Shelf, TextView>()

    private fun <T : View> find(id: Int): T = findViewById(id)

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContentView(R.layout.activity_album)
        relinkId = state?.getString("relink")
        shelf = Shelf.values()[state?.getInt("shelf") ?: 0]
        query = state?.getString("query").orEmpty()
        state?.getStringArrayList("selected")?.let { selected.addAll(it) }
        grid = find(R.id.albumGrid)

        val row = find<LinearLayout>(R.id.albumShelves)
        Shelf.values().forEach { s ->
            val chip = TextView(this).apply {
                setPadding(Ui.dp(context, 16), Ui.dp(context, 10), Ui.dp(context, 16), Ui.dp(context, 10))
                setOnClickListener { shelf = s; render(); grid.setSelection(0) }
            }
            row.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = Ui.dp(this@AlbumScreen, 8) })
            shelfViews[s] = chip
        }
        find<EditText>(R.id.albumSearch).apply {
            setText(query)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun afterTextChanged(s: Editable?) { query = s.toString(); render() }
            })
        }
        find<View>(R.id.albumMode).setOnClickListener {
            val modes = ViewMode.values()
            AlbumRepository.setMode(this, modes[(AlbumRepository.mode(this).ordinal + 1) % modes.size])
            buildAdapter()
        }
        grid.setOnItemClickListener { _, card, pos, _ ->
            val item = adapter.items[pos]
            when {
                selected.isNotEmpty() -> toggle(item)
                item.missing -> missingSheet(item)
                else -> openInStage(item, card)
            }
        }
        grid.setOnItemLongClickListener { _, _, pos, _ -> toggle(adapter.items[pos]); true }
        find<View>(R.id.actRename).setOnClickListener { rename() }
        find<View>(R.id.actPin).setOnClickListener {
            val pin = picked().any { !it.pinned }
            AlbumRepository.setPinned(this, selected, pin)
            finishSelection()
        }
        find<View>(R.id.actExport).setOnClickListener { Redaction.guard(this) { export(picked()) } }
        find<View>(R.id.actConvert).setOnClickListener {
            val ids = picked().filter { !it.missing }.map { it.asset.id }
            if (ids.isEmpty()) VailsToast.show(this, "Pilih item yang masih ada untuk dikonversi")
            else Ui.report(this, ModuleRouter(this, RouterPrefs.load(this)).convertAssets(ids))
        }
        find<View>(R.id.actDelete).setOnClickListener { confirmDelete() }
        find<View>(R.id.actCancel).setOnClickListener { selected.clear(); render(true) }

        buildAdapter()
        ThemeManager.bind(this, find(R.id.albumRoot)) { buildAdapter() }
    }

    override fun onResume() { super.onResume(); reload() }
    override fun onDestroy() { worker.shutdown(); super.onDestroy() }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString("relink", relinkId)
        out.putInt("shelf", shelf.ordinal)
        out.putString("query", query)
        out.putStringArrayList("selected", ArrayList(selected))
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (selected.isNotEmpty()) { selected.clear(); render(true) }
        else @Suppress("DEPRECATION") super.onBackPressed()
    }

    private fun reload() {
        val redacted = Redaction.active(this)
        worker.execute {
            val next = AlbumRepository.load(applicationContext, redacted)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                all = next
                selected.retainAll(next.map { it.asset.id }.toSet())
                render()
            }
        }
    }

    private fun buildAdapter() {
        val mode = AlbumRepository.mode(this)
        val position = grid.firstVisiblePosition
        adapter = AlbumAdapter(this, mode, selected)
        grid.numColumns = when (mode) { ViewMode.GRID2 -> 2; ViewMode.GRID3 -> 3; else -> 1 }
        val gap = if (mode == ViewMode.LIST || mode == ViewMode.TABLE) 0 else Ui.dp(this, 8)
        grid.horizontalSpacing = gap
        grid.verticalSpacing = gap
        grid.adapter = adapter
        find<TextView>(R.id.albumMode).text = mode.label
        render()
        grid.setSelection(position)
    }

    private fun render(redraw: Boolean = false) {
        val t = ThemeManager.current
        val c = t.colors
        find<View>(R.id.albumRoot).setBackgroundColor(c.background)
        listOf(R.id.albumHeading, R.id.albumSearch, R.id.albumMode, R.id.actRename, R.id.actPin,
            R.id.actExport, R.id.actConvert, R.id.actDelete, R.id.actCancel).forEach { find<TextView>(it).setTextColor(c.onBackground) }
        find<EditText>(R.id.albumSearch).setHintTextColor(c.muted)
        shelfViews.forEach { (s, v) ->
            v.text = "${s.label} ${all.count { it.on(s) }}"
            val on = s == shelf
            val key = on to t
            if (v.tag != key) {
                v.tag = key
                v.isSelected = on
                v.background = if (on) android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(c.primary, c.accent),
                ).apply { cornerRadius = Ui.dp(this@AlbumScreen, 20).toFloat() } else t.chip()
                if (on) v.setTextColor(c.onPrimary)
                else if (s == Shelf.NOTED) v.setTextColor(0xFFFBBF24.toInt())
                else v.setTextColor(t.chipTextColors())
            }
        }
        val redacted = Redaction.active(this)
        val shown = all.filter { it.on(shelf) && it.matches(query, redacted) }
            .sortedByDescending { it.pinned }
        adapter.submit(shown)
        if (redraw) adapter.notifyDataSetChanged()
        // Header tabel & status kosong memakai INVISIBLE/teks agar tata letak tidak melompat.
        find<View>(R.id.albumTableHeader).apply {
            visibility = if (AlbumRepository.mode(context) == ViewMode.TABLE) View.VISIBLE else View.GONE
            background = t.tableHeader()
        }
        find<TextView>(R.id.albumStatus).apply {
            setTextColor(c.muted)
            text = when {
                selected.isNotEmpty() -> "${selected.size} dipilih"
                all.isEmpty() -> "Belum ada unduhan atau capture."
                shown.isEmpty() -> "Tidak ada yang cocok."
                else -> "${shown.size} item"
            }
        }
        find<View>(R.id.albumSelectionBar).visibility = if (selected.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun openInStage(item: AlbumItem, card: View) {
        val at = IntArray(2).also { card.getLocationOnScreen(it) }
        val ids = adapter.items.filterNot { it.missing }.map { it.asset.id }
        ViewerQueue.offer(ViewerQueue.Request(ids, at[0] + card.width / 2f, at[1] + card.height / 2f))
        // Thumbnail yang terlihat menjadi elemen bersama; tanpa thumbnail, Stage memakai efek lama.
        val thumb = card.findViewById<android.widget.ImageView>(R.id.albumThumb)
        val bitmap = (thumb?.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
        com.vails.core.viewer.StageTransition.offer(
            if (thumb != null && thumb.isShown && bitmap != null) {
                val options = android.app.ActivityOptions.makeSceneTransitionAnimation(this, thumb, thumb.transitionName)
                com.vails.core.viewer.StageTransition.Pending(item.asset.id, bitmap, options.toBundle())
            } else null,
        )
        Ui.report(this, ModuleRouter(this, RouterPrefs.load(this)).openAsset(item.asset.id))
    }

    private fun toggle(item: AlbumItem) {
        if (!selected.remove(item.asset.id)) selected.add(item.asset.id)
        render(true)
    }

    private fun picked() = all.filter { it.asset.id in selected }

    private fun finishSelection() { selected.clear(); render(true); reload() }

    private fun rename() {
        val item = picked().singleOrNull() ?: return VailsToast.show(this, "Pilih tepat satu item untuk ganti nama")
        VailsInputSheet(this, "Ganti nama").field("Nama", item.asset.title).show { values ->
            val store = DownloadEngine.get(applicationContext).store
            AssetFiles.rename(this, store, item.asset.id, values[0].trim()).also { if (it == null) finishSelection() }
        }
    }

    private fun export(items: List<AlbumItem>) {
        val redact = if (Redaction.active(this)) RedactionOptions() else null
        VailsToast.show(this, "Mengekspor ${items.size} item…")
        worker.execute {
            val ok = items.count { item ->
                try {
                    val a = item.asset
                    ExportBundle.build(applicationContext, a, Library.notes.forAsset(a.id), Library.index.record(a.id), redact)
                    true
                } catch (e: Exception) {
                    false
                }
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                VailsToast.show(this, "$ok dari ${items.size} bundle tersimpan di folder Export")
                finishSelection()
            }
        }
    }

    private fun confirmDelete() {
        val ids = selected.toList()
        VailsDialog.Builder(this)
            .setTitle("Hapus ${ids.size} item?")
            .setMessage("Dipindahkan ke Sampah. Berkas dan catatan belum dihapus permanen.")
            .setNegativeButton("Batal", null)
            .setPositiveButton("Hapus") { _, _ ->
                ids.forEach { Library.trash.add(it) }
                finishSelection()
                VailsToast.undo(this, "${ids.size} item dihapus", {}) {
                    ids.forEach { Library.trash.restore(it) }
                    reload()
                }
            }
            .show()
    }

    private fun missingSheet(item: AlbumItem) {
        VailsSheet(this, "Berkas hilang").apply {
            text(item.asset.title)
            button("Tautkan ulang…") {
                relinkId = item.asset.id
                val type = when (item.asset.kind) { AssetKind.VIDEO -> "video/*"; AssetKind.PHOTO -> "image/*"; AssetKind.AUDIO -> "audio/*" }
                val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type)
                startActivityForResult(pick, REQ_RELINK)
            }
            button("Bersihkan dari Album") {
                Library.index.remove(item.asset.id)
                reload()
            }
            show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri: Uri = data?.data ?: return
        if (requestCode != REQ_RELINK || resultCode != RESULT_OK) return
        val record = relinkId?.let { Library.index.record(it) } ?: return
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {
            return VailsToast.show(this, "Izin berkas tidak bisa disimpan; pilih lokasi lain")
        }
        Library.index.put(record.copy(asset = record.asset.copy(uri = uri.toString())))
        reload()
    }

    private companion object { const val REQ_RELINK = 3001 }
}
