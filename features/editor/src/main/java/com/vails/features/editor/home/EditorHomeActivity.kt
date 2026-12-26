package com.vails.features.editor.home

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.content.res.ColorStateList
import android.graphics.drawable.RippleDrawable
import android.graphics.Color
import com.vails.core.R
import com.vails.core.theme.ThemeManager
import com.vails.core.ui.CloudHeaderView
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import com.vails.contract.EditorTier
import com.vails.contract.ModuleActions
import com.vails.contract.ModuleId
import com.vails.contract.ModulePayload
import com.vails.contract.ModuleResult
import com.vails.contract.ModuleRouter
import com.vails.features.editor.EditorProject
import java.io.File

private const val PICK = 1
private const val PICK_THUMB = 2
private val FPS = listOf("24", "30", "60")
private val BACKGROUNDS = listOf("Transparan", "Hitam", "Putih", "Hijau", "Biru")

class EditorHomeActivity : Activity() {
    override fun attachBaseContext(base: android.content.Context) =
        super.attachBaseContext(com.vails.core.ui.AppTools.scaled(base))

    // Warna mengikuti tema aktif aplikasi.
    private val theme get() = ThemeManager.current.colors
    private val BG get() = theme.background
    private val CARD get() = theme.surface
    private val ACCENT get() = theme.primary
    private val MUTED get() = theme.muted
    private val TEXT get() = theme.onBackground
    private var themeId = ""
    private lateinit var store: Store
    private lateinit var root: FrameLayout
    private lateinit var page: LinearLayout
    private lateinit var body: FrameLayout
    private lateinit var fab: TextView
    private lateinit var clear: TextView
    private lateinit var folderButton: TextView
    private var overlay: View? = null
    private var query = ""
    private var folder = ""
    private var pending: Runnable? = null
    private var draft: Draft? = null
    private var draftImage: ImageView? = null
    private val prefs by lazy { getSharedPreferences("editor_create", MODE_PRIVATE) }

    private class Draft(val uri: Uri, val thumb: String, val size: Long, val durationMs: Long)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        themeId = ThemeManager.activeId
        window.statusBarColor = BG
        window.navigationBarColor = BG
        root = FrameLayout(this).apply { setBackgroundColor(BG); fitsSystemWindows = true }
        page = column().apply { setPadding(dp(16), 0, dp(16), 0) }
        // Kepala berawan + signature, sama seperti beranda Downloader.
        val header = FrameLayout(this)
        header.addView(CloudHeaderView(this), FrameLayout.LayoutParams(-1, dp(176)))
        header.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_vails_signature)
            contentDescription = "Vails"
        }, FrameLayout.LayoutParams(dp(120), dp(82), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(28) })
        header.addView(text("Editor", 14f, MUTED), FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        page.addView(header)
        page.addView(button("Import Project", ACCENT, R.drawable.ic_download) { pickMedia() }, spaced())

        val search = EditText(this).apply {
            hint = "Cari project"; setSingleLine(); setTextColor(TEXT); setHintTextColor(MUTED)
            background = null
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun afterTextChanged(s: Editable) { query = s.toString(); refresh() }
            })
        }
        clear = button("✕", CARD) { search.setText("") }.apply { contentDescription = "Hapus pencarian" }
        folderButton = button("Semua", CARD, R.drawable.ic_folder_open) { chooseFolder() }
        val bar = LinearLayout(this)
        val box = LinearLayout(this).apply { background = shape(CARD); setPadding(dp(12), 0, 0, 0) }
        box.addView(icon(R.drawable.ic_search, MUTED), LinearLayout.LayoutParams(dp(20), dp(48)))
        box.addView(search, LinearLayout.LayoutParams(0, dp(48), 1f))
        box.addView(clear)
        bar.addView(box, LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(folderButton, LinearLayout.LayoutParams(-2, dp(48)).apply { leftMargin = dp(8) })
        page.addView(bar, spaced())

        body = FrameLayout(this)
        page.addView(body, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(12) })
        root.addView(page, FrameLayout.LayoutParams(-1, -1))
        fab = button("+", ACCENT) { showCreate() }.apply { textSize = 28f }
        root.addView(fab, FrameLayout.LayoutParams(dp(60), dp(60), Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, dp(20), dp(24))
        })
        setContentView(root)
        refresh()
    }

    private fun refresh() {
        body.removeAllViews()
        clear.visibility = if (query.isEmpty()) View.GONE else View.VISIBLE
        fab.visibility = if (store.items.isEmpty()) View.GONE else View.VISIBLE
        folderButton.text = folder.ifEmpty { "Semua" }
        val shown = store.items
            .filter { it.name.contains(query, true) && (folder.isEmpty() || it.folder == folder) }
            .sortedByDescending { it.pinned }
        if (shown.isEmpty()) {
            val empty = column().apply { gravity = Gravity.CENTER }
            empty.addView(icon(R.drawable.ic_vails_v_mark, ACCENT), LinearLayout.LayoutParams(dp(96), dp(72)).apply { bottomMargin = dp(16) })
            if (store.items.isEmpty()) {
                empty.addView(button("Buat Project", ACCENT) { showCreate() }, LinearLayout.LayoutParams(-2, dp(56)))
                empty.addView(text("Klik untuk membuat project pertama Anda!", 14f, MUTED), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(12) })
            } else empty.addView(text("Project tidak ditemukan", 14f, MUTED))
            body.addView(empty, FrameLayout.LayoutParams(-1, -1))
            return
        }
        val grid = column().apply { setPadding(0, 0, 0, dp(96)) }
        shown.chunked(2).forEach { pair ->
            val row = LinearLayout(this)
            pair.forEachIndexed { side, p ->
                val view = card(p)
                view.setOnClickListener { open(p) }
                view.setOnLongClickListener { actions(p, side); true }
                row.addView(view, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
            }
            if (pair.size == 1) row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
            grid.addView(row)
        }
        body.addView(ScrollView(this).apply { addView(grid) })
    }

    private fun card(p: Project) = column().apply {
        background = surface(CARD, true); setPadding(dp(8), dp(8), dp(8), dp(8))
        addView(ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = shape(theme.surfaceHigh); clipToOutline = true
            if (p.thumb.isEmpty()) { setImageResource(R.drawable.ic_editor); setColorFilter(ACCENT); scaleType = ImageView.ScaleType.CENTER }
            if (p.thumb.isNotEmpty()) setImageBitmap(BitmapFactory.decodeFile(p.thumb))
        }, LinearLayout.LayoutParams(-1, dp(104)))
        addView(text(p.name, 14f).apply {
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(0, dp(6), 0, dp(2))
            if (p.pinned) mark(this, R.drawable.ic_pin, ACCENT)
        })
        val size = android.text.format.Formatter.formatShortFileSize(context, p.size)
        addView(text("$size · ${p.durationMs / 1000} dtk", 12f, MUTED))
        addView(text("${p.res} · ${p.category}", 12f, MUTED))
    }

    // ---- Lapisan di atas beranda ----

    private fun show(view: View, dim: Int = 0x99000000.toInt()) {
        close()
        overlay = FrameLayout(this).apply {
            setBackgroundColor(dim); isClickable = true
            setOnClickListener { if (pending == null) close() }
            addView(view)
        }
        if (Build.VERSION.SDK_INT >= 31) {
            val blur = RenderEffect.createBlurEffect(24f, 24f, Shader.TileMode.CLAMP)
            page.setRenderEffect(blur); fab.setRenderEffect(blur)
        }
        root.addView(overlay, FrameLayout.LayoutParams(-1, -1))
    }

    private fun close() {
        // Panel dibatalkan: thumbnail sementara ikut dibuang.
        draft?.let { File(it.thumb).delete() }
        draft = null
        draftImage = null
        pending?.let { root.removeCallbacks(it) }
        pending = null
        overlay?.let { root.removeView(it) }
        overlay = null
        if (Build.VERSION.SDK_INT >= 31) { page.setRenderEffect(null); fab.setRenderEffect(null) }
    }

    private fun sheet(title: String, rows: List<Pair<String, () -> Unit>>, extra: View? = null) {
        val box = column().apply { background = shape(CARD); setPadding(dp(16), dp(16), dp(16), dp(16)); isClickable = true }
        box.addView(text(title, 18f))
        extra?.let { box.addView(it) }
        rows.forEach { (label, run) -> box.addView(button(label, BG) { close(); run() }, spaced()) }
        show(ScrollView(this).apply {
            addView(box)
            layoutParams = FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply { setMargins(dp(32), dp(32), dp(32), dp(32)) }
        })
    }

    private fun message(value: String) = sheet(value, listOf("Tutup" to {}))

    private fun ask(title: String, initial: String, done: (String) -> Unit) {
        val input = EditText(this).apply { setText(initial); setSingleLine(); setTextColor(TEXT); selectAll() }
        sheet(title, listOf("Simpan" to {
            val value = input.text.toString().trim()
            if (value.isNotEmpty()) done(value)
        }), input)
    }

    private fun chooseCategory(done: (String) -> Unit) = sheet("Pilih kategori",
        EditorTier.values().map { it.label }.map { c -> c to { done(c) } })

    private fun chooseFolder() {
        val names = listOf("") + store.items.map { it.folder }.filter { it.isNotEmpty() }.distinct()
        sheet("Folder", names.map { n -> n.ifEmpty { "Semua" } to { folder = n; refresh() } })
    }

    private fun actions(p: Project, side: Int) {
        val half = resources.displayMetrics.widthPixels / 2 - dp(18)
        val menu = column()
        fun item(label: String, run: () -> Unit) =
            menu.addView(button(label, CARD) { close(); run() }, spaced(6))
        item("Rename") { ask("Rename", p.name) { p.name = it; commit() } }
        item("Gandakan") { duplicate(p) }
        item("Hapus") {
            sheet("Hapus ${p.name}?", listOf("Hapus" to { delete(p) }, "Batal" to {}))
        }
        item("Bagikan") { send(p) }
        item(if (p.pinned) "Lepas pin" else "Pin") { p.pinned = !p.pinned; commit() }
        item("Masukkan ke folder") { ask("Nama folder", p.folder) { p.folder = it; commit() } }
        item("Kirim ke Converter") { toConverter(p) }
        item("Lainnya") {
            sheet("Lainnya", listOf("Keluarkan dari folder" to { p.folder = ""; folder = ""; commit() }))
        }
        val layer = FrameLayout(this)
        fun place(left: Boolean) = FrameLayout.LayoutParams(half, -2, (if (left) Gravity.START else Gravity.END) or Gravity.CENTER_VERTICAL)
            .apply { setMargins(dp(12), 0, dp(12), 0) }
        layer.addView(card(p), place(side == 0))
        layer.addView(ScrollView(this).apply { addView(menu) }, place(side != 0))
        show(layer)
    }

    private fun open(p: Project) {
        val loading = column().apply { gravity = Gravity.CENTER; isClickable = true }
        loading.addView(ProgressBar(this))
        loading.addView(text("Memuat ${p.name}…", 16f))
        show(loading, BG)
        pending = Runnable {
            pending = null
            close()
            startActivity(Intent(this, EditorActivity::class.java)
                .putExtra(EditorActivity.ID, p.id)
                .putExtra(EditorActivity.URI, p.uri)
                .putExtra(EditorActivity.TIER, p.category.uppercase(java.util.Locale.ROOT)))
        }.also { root.postDelayed(it, 600) }
    }

    private fun toConverter(p: Project) {
        if (p.uri.isEmpty()) return message("Project kosong belum punya media")
        val result = ModuleRouter(this).route(ModuleId.CONVERTER,
            ModulePayload(ModuleActions.CONVERT, listOf(Uri.parse(p.uri))))
        if (result is ModuleResult.Failure) message(result.reason)
    }

    private fun duplicate(p: Project) {
        val copy = p.copy(id = newId(), name = p.name + " salinan", pinned = false)
        runCatching { File(filesDir, "editor_${p.id}.json").copyTo(File(filesDir, "editor_${copy.id}.json")) }
        add(copy)
    }

    private fun delete(p: Project) {
        store.items.remove(p)
        File(filesDir, "editor_${p.id}.json").delete()
        if (store.items.none { it.thumb == p.thumb }) File(p.thumb).delete()
        commit()
    }

    // ---- Data ----

    private fun commit() { store.save(); refresh() }
    private fun add(p: Project) { store.items.add(0, p); commit() }
    private fun newId() = System.currentTimeMillis()

    private fun send(p: Project) {
        if (p.uri.isEmpty()) return message("Project kosong belum punya berkas untuk dibagikan")
        val uri = Uri.parse(p.uri)
        val intent = Intent(Intent.ACTION_SEND).setType(contentResolver.getType(uri) ?: "video/*").putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        intent.clipData = ClipData.newRawUri("project", uri)
        runCatching { startActivity(Intent.createChooser(intent, p.name)) }
            .onFailure { message("Berkas tidak bisa dibagikan") }
    }

    private fun pickMedia() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).setType("video/*").addCategory(Intent.CATEGORY_OPENABLE)
        runCatching { startActivityForResult(intent, PICK) }.onFailure { message("Pemilih berkas tidak tersedia") }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK || (requestCode != PICK && requestCode != PICK_THUMB)) return
        runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        if (requestCode == PICK_THUMB) return loadDraft(uri)
        chooseCategory { category ->
            Thread {
                val result = runCatching { read(uri, category) }
                runOnUiThread {
                    result.onSuccess { add(it) }.onFailure { message("Video tidak bisa dibaca") }
                }
            }.start()
        }
    }

    private fun read(uri: Uri, category: String): Project {
        var name = "Impor"
        var size = 0L
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst()) { name = it.getString(0) ?: name; size = it.getLong(1) }
        }
        val meta = MediaMetadataRetriever()
        try {
            meta.setDataSource(this, uri)
            fun number(key: Int) = meta.extractMetadata(key)?.toLongOrNull() ?: 0L
            var w = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            var h = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            if (number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0L) w = h.also { h = w }
            val id = newId()
            var thumb = ""
            meta.getFrameAtTime(0)?.let { frame ->
                val file = File(filesDir, "thumb_$id.jpg")
                val small = Bitmap.createScaledBitmap(frame, 320, (320 * frame.height / frame.width).coerceAtLeast(1), true)
                file.outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 80, it) }
                thumb = file.path
            }
            return Project(id, name, category, uri.toString(), thumb, size,
                number(MediaMetadataRetriever.METADATA_KEY_DURATION), "$w×$h")
        } finally {
            meta.release()
        }
    }

    // ---- Panel Buat Project ----

    private fun showCreate() {
        var fps = prefs.getString("fps", "").orEmpty()
        var mode = prefs.getString("mode", "").orEmpty()
        var background = prefs.getString("bg", "").orEmpty()

        val panel = column().apply {
            isClickable = true
            setPadding(dp(16), dp(8), dp(16), dp(16))
            this.background = GradientDrawable().apply {
                setColor(CARD)
                val r = dp(24).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
        }
        panel.addView(button("✕", BG) { close() }.apply { contentDescription = "Batal" },
            LinearLayout.LayoutParams(dp(48), dp(48)).apply { gravity = Gravity.END })

        val media = ImageView(this).apply {
            this.background = shape(BG); clipToOutline = true
            scaleType = ImageView.ScaleType.CENTER
            setImageResource(android.R.drawable.ic_menu_gallery)
            contentDescription = "Pilih gambar thumbnail"
            setOnClickListener { pickThumb() }
        }
        val auto = "vails %02d".format(prefs.getInt("unnamed", 0) + 1)
        val name = EditText(this).apply { hint = auto; setSingleLine(); setTextColor(TEXT); setHintTextColor(MUTED) }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(media, LinearLayout.LayoutParams(dp(80), dp(80)))
        top.addView(name, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(12) })
        top.addView(button("✕", CARD) { name.setText("") }.apply { contentDescription = "Hapus nama" })
        panel.addView(top, LinearLayout.LayoutParams(-1, -2))

        val preview = View(this)
        fun paint() {
            val color = mapOf("Hitam" to Color.BLACK, "Putih" to Color.WHITE,
                "Hijau" to 0xFF00B140.toInt(), "Biru" to 0xFF1F4FD8.toInt())[background]
            preview.background = GradientDrawable().apply {
                setColor(color ?: Color.TRANSPARENT)
                if (background == "Transparan") setStroke(dp(2), MUTED, dp(6).toFloat(), dp(4).toFloat())
                else setStroke(dp(1), MUTED)
            }
        }

        val options = LinearLayout(this)
        fun dropdown(key: String, title: String, values: List<String>, current: String, pick: (String) -> Unit) {
            fun label(v: String) = (if (v.isEmpty()) title else if (key == "fps") "$v fps" else v) + " ▾"
            val view = button(label(current), BG) {}
            view.setOnClickListener {
                val menu = PopupMenu(this, view)
                values.forEach { menu.menu.add(label(it).removeSuffix(" ▾")) }
                menu.setOnMenuItemClickListener { item ->
                    val value = if (key == "fps") item.title.toString().removeSuffix(" fps") else item.title.toString()
                    prefs.edit().putString(key, value).apply()
                    view.text = label(value)
                    pick(value)
                    true
                }
                menu.show()
            }
            options.addView(view, LinearLayout.LayoutParams(0, dp(48), 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
        }
        dropdown("fps", "FPS", FPS, fps) { fps = it }
        dropdown("mode", "Mode", EditorTier.values().map { it.label }, mode) { mode = it }
        dropdown("bg", "Latar", BACKGROUNDS, background) { background = it; paint() }
        panel.addView(options, spaced())

        fun number(value: String) = EditText(this).apply {
            setText(value); setSingleLine(); setTextColor(TEXT)
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf<InputFilter>(InputFilter.LengthFilter(4))
        }
        val x = number("1080")
        val y = number("1920")
        fun resize() {
            val w = x.text.toString().toIntOrNull()?.coerceAtLeast(1) ?: 1
            val h = y.text.toString().toIntOrNull()?.coerceAtLeast(1) ?: 1
            val max = dp(120)
            preview.layoutParams = FrameLayout.LayoutParams(
                (max * w / maxOf(w, h)).coerceAtLeast(dp(4)), (max * h / maxOf(w, h)).coerceAtLeast(dp(4)), Gravity.CENTER)
        }
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: Editable) = resize()
        }
        x.addTextChangedListener(watcher)
        y.addTextChangedListener(watcher)
        val canvas = FrameLayout(this).apply { this.background = shape(BG); addView(preview) }
        val sizes = column()
        sizes.addView(text("Ukuran X", 13f, MUTED)); sizes.addView(x, LinearLayout.LayoutParams(-1, -2))
        sizes.addView(text("Ukuran Y", 13f, MUTED)); sizes.addView(y, LinearLayout.LayoutParams(-1, -2))
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(canvas, LinearLayout.LayoutParams(dp(140), dp(140)))
        row.addView(sizes, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(12) })
        panel.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        paint()
        resize()

        val warning = text("", 13f, 0xFFFFB4AB.toInt()).apply { gravity = Gravity.CENTER }
        panel.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        panel.addView(warning)
        panel.addView(button("Create", ACCENT) {
            val w = x.text.toString().toIntOrNull() ?: 0
            val h = y.text.toString().toIntOrNull() ?: 0
            if (fps.isEmpty() || mode.isEmpty() || background.isEmpty()) warning.text = "Pilih FPS, mode, dan latar dulu"
            else if (w <= 0 || h <= 0) warning.text = "Ukuran X dan Y harus lebih dari 0"
            else {
                val typed = name.text.toString().trim()
                if (typed.isEmpty()) prefs.edit().putInt("unnamed", prefs.getInt("unnamed", 0) + 1).apply()
                val d = draft
                draft = null // thumbnail sekarang milik project
                close()
                add(Project(newId(), typed.ifEmpty { auto }, mode, thumb = d?.thumb.orEmpty(),
                    res = "$w×$h", fps = fps.toInt(), background = background))
            }
        }, spaced(8))

        val sheet = ScrollView(this).apply { isFillViewport = true; addView(panel) }
        val height = (root.height * 0.6f).toInt()
        sheet.layoutParams = FrameLayout.LayoutParams(-1, height, Gravity.BOTTOM)
        show(sheet)
        draftImage = media // sesudah show(), yang membersihkan panel lama
        sheet.translationY = height.toFloat()
        sheet.animate().translationY(0f).setDuration(220)
    }

    /** Gambar sampul saja; media project ditambahkan dari dalam editor. */
    private fun pickThumb() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
        runCatching { startActivityForResult(intent, PICK_THUMB) }
    }

    private fun loadDraft(uri: Uri) {
        val target = draftImage ?: return
        Thread {
            val result = runCatching { readImage(uri, "cover") }
            runOnUiThread {
                val d = result.getOrNull() ?: return@runOnUiThread
                // Panel sudah ditutup sebelum gambar selesai dibaca.
                if (draftImage !== target) { File(d.thumb).delete(); return@runOnUiThread }
                draft?.let { File(it.thumb).delete() }
                draft = d
                target.scaleType = ImageView.ScaleType.CENTER_CROP
                target.setImageBitmap(BitmapFactory.decodeFile(d.thumb))
            }
        }.start()
    }

    /** Ambil media yang ditambahkan di editor; tanpa sampul pilihan, thumbnail mengikuti isinya. */
    private fun syncFromEditor() {
        val changed = store.items.mapNotNull { p ->
            val uri = runCatching { EditorProject.decode(File(filesDir, "editor_${p.id}.json").readText()).uri }.getOrNull()
            if (uri.isNullOrEmpty() || uri == p.uri) null else p to Uri.parse(uri)
        }
        if (changed.isEmpty()) return
        Thread {
            val results = changed.map { (p, uri) ->
                Triple(p, uri, runCatching {
                    if (contentResolver.getType(uri)?.startsWith("image/") == true) readImage(uri, "thumb")
                    else read(uri, "").let { Draft(uri, it.thumb, it.size, it.durationMs) }
                }.getOrNull())
            }
            runOnUiThread {
                results.forEach { (p, uri, info) ->
                    p.uri = uri.toString()
                    p.size = info?.size ?: 0L
                    p.durationMs = info?.durationMs ?: 0L
                    val fresh = info?.thumb.orEmpty()
                    if (File(p.thumb).name.startsWith("cover_")) {
                        if (fresh.isNotEmpty()) File(fresh).delete()
                    } else {
                        val old = p.thumb
                        p.thumb = fresh
                        if (old.isNotEmpty() && store.items.none { it.thumb == old }) File(old).delete()
                    }
                }
                commit()
            }
        }.start()
    }

    override fun onResume() {
        super.onResume()
        if (themeId != ThemeManager.activeId) return recreate()
        syncFromEditor()
    }

    private fun readImage(uri: Uri, prefix: String): Draft {
        fun decode(options: BitmapFactory.Options) =
            contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, options) }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        decode(bounds)
        val bitmap = decode(BitmapFactory.Options().apply {
            inSampleSize = (maxOf(bounds.outWidth, bounds.outHeight) / 320).coerceAtLeast(1)
        }) ?: error("gambar tidak terbaca")
        val file = File(filesDir, "${prefix}_${System.nanoTime()}.jpg")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 80, it) }
        val size = contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst()) it.getLong(0) else 0L
        } ?: 0L
        return Draft(uri, file.path, size, 0L)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        @Suppress("DEPRECATION")
        if (overlay != null) close() else super.onBackPressed()
    }

    // ---- Komponen kecil ----

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun shape(color: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(12).toFloat() }
    private fun spaced(top: Int = 12) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(top) }
    private fun text(value: String, sp: Float, color: Int = TEXT) = TextView(this).apply {
        text = value; textSize = sp; setTextColor(color)
    }
    private fun icon(res: Int, tint: Int) = ImageView(this).apply { setImageResource(res); setColorFilter(tint) }
    private fun mark(view: TextView, res: Int, tint: Int) {
        val d = getDrawable(res)!!.mutate().apply { setTint(tint); setBounds(0, 0, dp(18), dp(18)) }
        view.setCompoundDrawablesRelative(d, null, null, null)
        view.compoundDrawablePadding = dp(6)
    }
    private fun surface(color: Int, outline: Boolean = false) = RippleDrawable(ColorStateList.valueOf(theme.ripple),
        shape(color).apply { if (outline) setStroke(dp(1), theme.outline) }, null)

    private fun button(label: String, color: Int, icon: Int = 0, run: () -> Unit) = text(label, 14f, if (color == ACCENT) theme.onPrimary else TEXT).apply {
        gravity = Gravity.CENTER; background = surface(color); minWidth = dp(48); minHeight = dp(48)
        setPadding(dp(12), 0, dp(12), 0); isFocusable = true
        setOnClickListener { run() }
        if (icon != 0) {
            mark(this, icon, currentTextColor)
            // Ikon dan teks tetap berdampingan di tengah tombol lebar.
            gravity = Gravity.CENTER_VERTICAL
            addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                val content = paint.measureText(text.toString()) + compoundDrawablePadding + dp(18)
                val side = ((v.width - content) / 2).toInt().coerceAtLeast(dp(12))
                if (paddingLeft != side && v.width > dp(200)) v.post { v.setPadding(side, 0, side, 0) }
            }
        }
    }
}
