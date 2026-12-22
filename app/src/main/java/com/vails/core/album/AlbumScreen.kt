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
import com.vails.contract.LibraryEvents
import com.vails.contract.ModuleRouter
import com.vails.contract.PendingIndex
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
    private lateinit var stage: AlbumStage

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContentView(R.layout.activity_album)
        val root = findViewById<View>(R.id.albumRoot)
        stage = AlbumStage(this, root).also { it.create(state) }
        ThemeManager.bind(this, root) { stage.buildAdapter() }
    }

    override fun onResume() { super.onResume(); stage.reload() }
    override fun onDestroy() { stage.close(); super.onDestroy() }
    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); stage.save(out) }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!stage.back()) @Suppress("DEPRECATION") super.onBackPressed()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        stage.result(requestCode, resultCode, data)
    }
}

/** Isi Album; dipakai AlbumScreen dan stage beranda. */
class AlbumStage(private val activity: Activity, private val root: View) {
    private val worker = Executors.newSingleThreadExecutor()
    private val selected = LinkedHashSet<String>()
    private var all: List<AlbumItem> = emptyList()
    private var shelf = Shelf.ALL
    private var query = ""
    private var month: String? = null
    private val monthViews = LinkedHashMap<String, TextView>()
    private var relinkId: String? = null
    private lateinit var grid: GridView
    private lateinit var adapter: AlbumAdapter
    private val shelfViews = LinkedHashMap<Shelf, TextView>()

    private fun <T : View> find(id: Int): T = root.findViewById(id)

    private val libraryChanged: () -> Unit = {
        activity.runOnUiThread { if (!activity.isDestroyed && !worker.isShutdown) reload() }
    }

    fun create(state: Bundle?) {
        relinkId = state?.getString("relink")
        shelf = Shelf.values()[state?.getInt("shelf") ?: 0]
        query = state?.getString("query").orEmpty()
        month = state?.getString("month")
        state?.getStringArrayList("selected")?.let { selected.addAll(it) }
        grid = find(R.id.albumGrid)

        val row = find<LinearLayout>(R.id.albumShelves)
        Shelf.values().forEach { s ->
            val chip = TextView(activity).apply {
                setPadding(Ui.dp(context, 16), Ui.dp(context, 10), Ui.dp(context, 16), Ui.dp(context, 10))
                setOnClickListener { shelf = s; render(); grid.setSelection(0); fadeContent() }
            }
            row.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = Ui.dp(activity, 8) })
            shelfViews[s] = chip
        }
        find<TextView>(R.id.albumHeading).apply {
            text = "Viewer"
            visibility = View.VISIBLE
            // Di beranda, header awan sudah memberi judul: baris ini dilepas agar media lebih banyak.
            if (activity !is AlbumScreen) (parent as View).visibility = View.GONE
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
            AlbumRepository.setMode(activity, modes[(AlbumRepository.mode(activity).ordinal + 1) % modes.size])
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
            AlbumRepository.setPinned(activity, selected, pin)
            finishSelection()
        }
        find<View>(R.id.actExport).setOnClickListener { Redaction.guard(activity) { export(picked()) } }
        find<View>(R.id.actConvert).setOnClickListener {
            val ids = picked().filter { !it.missing }.map { it.asset.id }
            if (ids.isEmpty()) VailsToast.show(activity, "Pilih item yang masih ada untuk dikonversi")
            else Ui.report(activity, ModuleRouter(activity, RouterPrefs.load(activity)).convertAssets(ids))
        }
        find<View>(R.id.actDelete).setOnClickListener { confirmDelete() }
        find<View>(R.id.actCancel).setOnClickListener { selected.clear(); render(true) }

        buildAdapter()
        LibraryEvents.add(libraryChanged)
    }

    fun close() { LibraryEvents.remove(libraryChanged); worker.shutdown() }

    fun save(out: Bundle) {
        out.putString("relink", relinkId)
        out.putInt("shelf", shelf.ordinal)
        out.putString("query", query)
        out.putString("month", month)
        out.putStringArrayList("selected", ArrayList(selected))
    }

    /** true bila tombol kembali dipakai untuk membatalkan pilihan. */
    fun back(): Boolean {
        if (selected.isEmpty()) return false
        selected.clear(); render(true)
        return true
    }

    fun reload() {
        val redacted = Redaction.active(activity)
        worker.execute {
            PendingIndex.retry(activity.applicationContext)
            val next = AlbumRepository.load(activity.applicationContext, redacted)
            activity.runOnUiThread {
                if (activity.isDestroyed) return@runOnUiThread
                all = next
                selected.retainAll(next.map { it.asset.id }.toSet())
                render()
            }
        }
    }

    private fun fadeContent() {
        grid.animate().cancel()
        grid.alpha = 0.4f
        grid.animate().alpha(1f).setDuration(150).start()
    }

    fun buildAdapter() {
        val mode = AlbumRepository.mode(activity)
        val position = grid.firstVisiblePosition
        adapter = AlbumAdapter(activity, mode, selected)
        grid.numColumns = when (mode) { ViewMode.GRID2 -> 2; ViewMode.GRID3 -> 3; else -> 1 }
        val gap = if (mode == ViewMode.LIST || mode == ViewMode.TABLE) 0 else Ui.dp(activity, 8)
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
        find<EditText>(R.id.albumSearch).apply {
            setHintTextColor(c.muted)
            background = ThemeManager.current.chip()
            setPadding(Ui.dp(activity, 16), 0, Ui.dp(activity, 16), 0)
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0)
            compoundDrawableTintList = android.content.res.ColorStateList.valueOf(c.muted)
            compoundDrawablePadding = Ui.dp(activity, 12)
        }
        find<View>(R.id.albumSelectionBar).background = ThemeManager.current.card(16f)
        find<View>(R.id.albumBrowse).background = t.card(20f)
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
                ).apply { cornerRadius = Ui.dp(activity, 20).toFloat() } else t.chip()
                if (on) v.setTextColor(c.onPrimary)
                else if (s == Shelf.NOTED) v.setTextColor(0xFFFBBF24.toInt())
                else v.setTextColor(t.chipTextColors())
            }
        }
        renderMonths()
        val redacted = Redaction.active(activity)
        val shown = all.filter { (month == null || monthOf(it) == month) && it.on(shelf) && it.matches(query, redacted) }
            .sortedByDescending { it.pinned }
        adapter.submit(shown)
        if (redraw) adapter.notifyDataSetChanged()
        // Header tabel & status kosong memakai INVISIBLE/teks agar tata letak tidak melompat.
        find<View>(R.id.albumTableHeader).apply {
            visibility = if (AlbumRepository.mode(context) == ViewMode.TABLE) View.VISIBLE else View.GONE
            background = t.tableHeader()
        }
        find<TextView>(R.id.albumStatus).apply {
            setTextColor(if (selected.isNotEmpty()) c.primary else c.muted)
            text = when {
                selected.isNotEmpty() -> "✓ Mode pilih · ${selected.size} dipilih"
                all.isEmpty() -> "Belum ada unduhan atau capture."
                shown.isEmpty() -> "Tidak ada yang cocok."
                else -> "${shown.size} item"
            }
        }
        val bar = find<View>(R.id.albumSelectionBar)
        val opening = bar.visibility != View.VISIBLE && selected.isNotEmpty()
        bar.visibility = if (selected.isEmpty()) View.GONE else View.VISIBLE
        if (opening) {
            bar.alpha = 0f
            bar.translationY = Ui.dp(activity, 16).toFloat()
            bar.animate().alpha(1f).translationY(0f).setDuration(180).start()
        }
        // Rename hanya untuk satu item; Hapus diberi warna bahaya.
        find<View>(R.id.actRename).apply {
            isEnabled = selected.size == 1
            alpha = if (isEnabled) 1f else 0.4f
        }
        find<TextView>(R.id.actDelete).setTextColor(c.bad)
    }

    private fun monthOf(item: AlbumItem): String? = item.asset.capturedAt.takeIf { it > 0 }
        ?.let { java.text.SimpleDateFormat("MMM yyyy", java.util.Locale("id", "ID")).format(java.util.Date(it)) }

    /** Album otomatis per bulan. Chip hanya dibuat ulang bila daftar bulannya berubah (anti-blink). */
    private fun renderMonths() {
        val groups = all.sortedByDescending { it.asset.capturedAt }.mapNotNull { monthOf(it) }.groupingBy { it }.eachCount()
        if (month != null && month !in groups) month = null
        val row = find<LinearLayout>(R.id.albumShelves)
        if (groups.keys.toList() != monthViews.keys.toList()) {
            monthViews.values.forEach { row.removeView(it) }
            monthViews.clear()
            groups.keys.forEach { key ->
                val chip = TextView(activity).apply {
                    setPadding(Ui.dp(context, 16), Ui.dp(context, 10), Ui.dp(context, 16), Ui.dp(context, 10))
                    setOnClickListener { month = if (month == key) null else key; render(); grid.setSelection(0); fadeContent() }
                }
                row.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = Ui.dp(activity, 8) })
                monthViews[key] = chip
            }
        }
        val t = ThemeManager.current
        monthViews.forEach { (key, v) ->
            val on = key == month
            v.text = (if (on) "✓ " else "") + "$key ${groups[key]}"
            val tag = on to t
            if (v.tag != tag) {
                v.tag = tag
                v.background = t.chip()
                v.isSelected = on
                v.setTextColor(t.chipTextColors())
            }
        }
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
                val options = android.app.ActivityOptions.makeSceneTransitionAnimation(activity, thumb, thumb.transitionName)
                com.vails.core.viewer.StageTransition.Pending(item.asset.id, bitmap, options.toBundle())
            } else null,
        )
        Ui.report(activity, ModuleRouter(activity, RouterPrefs.load(activity)).openAsset(item.asset.id))
    }

    private fun toggle(item: AlbumItem) {
        if (!selected.remove(item.asset.id)) selected.add(item.asset.id)
        render(true)
    }

    private fun picked() = all.filter { it.asset.id in selected }

    private fun finishSelection() { selected.clear(); render(true); reload() }

    private fun rename() {
        val item = picked().singleOrNull() ?: return VailsToast.show(activity, "Pilih tepat satu item untuk ganti nama")
        VailsInputSheet(activity, "Ganti nama").field("Nama", item.asset.title).show { values ->
            val store = DownloadEngine.get(activity.applicationContext).store
            AssetFiles.rename(activity, store, item.asset.id, values[0].trim()).also { if (it == null) finishSelection() }
        }
    }

    private fun export(items: List<AlbumItem>) {
        val redact = if (Redaction.active(activity)) RedactionOptions() else null
        VailsToast.show(activity, "Mengekspor ${items.size} item…")
        worker.execute {
            val ok = items.count { item ->
                try {
                    val a = item.asset
                    ExportBundle.build(activity.applicationContext, a, Library.notes.forAsset(a.id), Library.index.record(a.id), redact)
                    true
                } catch (e: Exception) {
                    false
                }
            }
            activity.runOnUiThread {
                if (activity.isDestroyed) return@runOnUiThread
                VailsToast.show(activity, "$ok dari ${items.size} bundle tersimpan di folder Export")
                finishSelection()
            }
        }
    }

    private fun confirmDelete() {
        val ids = selected.toList()
        VailsDialog.Builder(activity)
            .setTitle("Hapus ${ids.size} item?")
            .setMessage("Dipindahkan ke Sampah. Berkas dan catatan belum dihapus permanen.")
            .setNegativeButton("Batal", null)
            .setPositiveButton("Hapus") { _, _ ->
                ids.forEach { Library.trash.add(it) }
                finishSelection()
                VailsToast.undo(activity, "${ids.size} item dihapus", {}) {
                    ids.forEach { Library.trash.restore(it) }
                    reload()
                }
            }
            .show()
    }

    private fun missingSheet(item: AlbumItem) {
        VailsSheet(activity, "Berkas hilang").apply {
            text(item.asset.title)
            button("Tautkan ulang…") {
                relinkId = item.asset.id
                val type = when (item.asset.kind) { AssetKind.VIDEO -> "video/*"; AssetKind.PHOTO -> "image/*"; AssetKind.AUDIO -> "audio/*" }
                val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type)
                activity.startActivityForResult(pick, REQ_RELINK)
            }
            button("Bersihkan dari Album") {
                Library.index.remove(item.asset.id)
                reload()
            }
            show()
        }
    }

    fun result(requestCode: Int, resultCode: Int, data: Intent?) {
        val uri: Uri = data?.data ?: return
        if (requestCode != REQ_RELINK || resultCode != Activity.RESULT_OK) return
        val record = relinkId?.let { Library.index.record(it) } ?: return
        try {
            activity.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {
            return VailsToast.show(activity, "Izin berkas tidak bisa disimpan; pilih lokasi lain")
        }
        Library.index.put(record.copy(asset = record.asset.copy(uri = uri.toString())))
        reload()
    }

    private companion object { const val REQ_RELINK = 3001 }
}
