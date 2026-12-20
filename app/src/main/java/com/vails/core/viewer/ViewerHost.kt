package com.vails.core.viewer

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.graphics.drawable.GradientDrawable
import android.media.ExifInterface
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.vails.contract.AssetKind
import com.vails.contract.AssetResolver
import com.vails.contract.MediaAsset
import com.vails.contract.MediaNote
import com.vails.contract.ModuleResult
import com.vails.contract.ModuleRouter
import com.vails.contract.TimeFormat
import com.vails.core.R
import com.vails.core.RouterPrefs
import com.vails.core.ui.IconChip
import com.vails.core.ui.Icons
import com.vails.core.library.FrameBookmark
import com.vails.core.downloader.UrlRules
import com.vails.core.library.Library
import com.vails.core.theme.ThemeApplier
import com.vails.core.theme.ThemeManager
import com.vails.core.ui.Ui
import java.io.File
import java.lang.ref.WeakReference
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

/**
 * Unified Viewer: satu shell untuk Video, Foto, dan Audio.
 *  - Video: TextureView + MediaPlayer. Foto: ImageView. Audio: sampul + waveform + penanda lirik/transkrip.
 *  - Kontrol: play/pause, scrub, kecepatan, ulang/loop A-B, zoom (cubit/ketuk dua kali), capture, bookmark/filmstrip,
 *    bandingkan A/B, File Inspector, handoff via ModuleRouter, zona gestur satu tangan.
 *  - Seluruh warna/font dari ThemeManager (ikut hot-preview); aksen indikator = ThemeManager.accentFor("viewer").
 * Hanya memakai API platform (tanpa Media3) agar build tetap ringan di Code on the Go.
 */
class ViewerHost : Activity(), PlayerController.Listener {

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var generation = 0

    private lateinit var router: ModuleRouter
    private lateinit var player: PlayerController
    private lateinit var asset: MediaAsset
    private var playlist: List<MediaAsset> = emptyList()
    private var index = 0

    // ---- view ----
    private lateinit var root: FrameLayout
    private lateinit var zoom: ZoomLayout
    private lateinit var mediaHolder: FrameLayout
    private lateinit var topBar: LinearLayout
    private lateinit var bottomPanel: LinearLayout
    private lateinit var titleView: TextView
    private lateinit var counterView: TextView
    private lateinit var hintView: TextView
    private lateinit var typeBadge: TextView
    private lateinit var noteBtn: TextView
    private lateinit var notesChip: TextView
    private lateinit var redactChip: IconChip
    private lateinit var stateBox: LinearLayout
    private lateinit var stateText: TextView
    private lateinit var stateActions: LinearLayout
    private var stateIsError = false
    private var playingNow = false
    private lateinit var markerText: TextView
    private lateinit var waveform: WaveformView
    private lateinit var filmstripScroll: HorizontalScrollView
    private lateinit var filmstrip: LinearLayout
    private lateinit var seekBar: SeekBar
    private lateinit var timeCur: TextView
    private lateinit var timeTotal: TextView
    private lateinit var transportRow: LinearLayout
    private lateinit var seekRow: LinearLayout
    private lateinit var playBtn: IconChip
    private lateinit var speedBtn: TextView
    private lateinit var loopBtn: TextView
    private lateinit var abBtn: TextView
    private lateinit var bookmarkBtn: TextView
    private lateinit var captureBtn: TextView
    private val chips = ArrayList<TextView>()

    private var textureView: TextureView? = null
    private var photoView: ImageView? = null
    private var photoBitmap: Bitmap? = null
    private var videoW = 0
    private var videoH = 0
    private var controlsVisible = true
    private var seeking = false
    private var captureAfterSeek = false

    private var markers: List<Marker> = emptyList()
    private var lastMarkerIdx = -2
    private var currentBookmarks: List<FrameBookmark> = emptyList()
    private val speeds = floatArrayOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
    private val inspector by lazy { FileInspector(this) }

    // ------------------------------------------------------------------------------------ lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        active = WeakReference(this)
        router = ModuleRouter(this, RouterPrefs.load(this))
        player = PlayerController(this, this)

        val startAsset = resolveStartAsset()
        if (startAsset == null) {
            Toast.makeText(this, "Berkas tidak ditemukan", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        buildPlaylist(startAsset)
        buildUi()
        ThemeManager.bind(this, root) { t -> applyTheme(t) }
        loadAsset(asset, intent.getLongExtra(com.vails.core.viewer.ViewerEntry.EXTRA_POSITION_MS, 0L).toInt())
    }

    private fun resolveStartAsset(): MediaAsset? {
        val id = intent.getStringExtra(ViewerEntry.EXTRA_ASSET_ID)
        if (id != null) Library.index.resolve(id)?.let { return it }
        val data = intent.data ?: return null
        return AssetFactory.fromUri(this, data)
    }

    private fun buildPlaylist(start: MediaAsset) {
        val all = Library.index.all().map { it.asset }
        val idx = all.indexOfFirst { it.id == start.id }
        if (idx >= 0) {
            playlist = all; index = idx; asset = all[idx]
        } else {
            playlist = listOf(start); index = 0; asset = start
        }
    }

    override fun onPause() {
        player.pause()
        super.onPause()
    }

    override fun onDestroy() {
        generation++
        main.removeCallbacksAndMessages(null)
        player.release()
        worker.shutdownNow()
        if (active?.get() === this) active = null
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        mediaHolder.post { fitVideo() }
    }

    // ------------------------------------------------------------------------------------ UI

    private fun dp(v: Int) = Ui.dp(this, v)

    private fun iconChip(@androidx.annotation.DrawableRes res: Int, desc: String, onClick: (View) -> Unit): IconChip = IconChip(this).apply {
        setIconRes(res, desc)
        gravity = Gravity.CENTER
        minWidth = dp(48)
        minimumWidth = dp(48)
        minHeight = dp(48)
        setOnClickListener { v -> onClick(v) }
        chips += this
    }.also {
        it.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(dp(3), 0, dp(3), 0) }
    }

    private fun chip(text: String, onClick: (View) -> Unit): TextView = TextView(this).apply {
        this.text = text
        textSize = 13f
        gravity = Gravity.CENTER
        setPadding(dp(12), dp(8), dp(12), dp(8))
        minWidth = dp(48)   // area sentuh minimal 48dp
        minHeight = dp(48)
        setOnClickListener { v -> onClick(v) }
        chips += this
    }.also {
        it.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(dp(3), 0, dp(3), 0) }
    }

    private fun buildUi() {
        root = FrameLayout(this)

        mediaHolder = FrameLayout(this)
        zoom = ZoomLayout(this).apply {
            addView(mediaHolder, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            onSingleTap = { toggleControls() }
            onDoubleTap = { zone, x, y -> perform(GestureZonePrefs.get(this@ViewerHost, zone), x, y) }
        }
        root.addView(zoom, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // ---- bar atas ----
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        topBar.addView(iconChip(R.drawable.ic_chevron_left, "Kembali") { finish() })
        titleView = TextView(this).apply {
            textSize = 16f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(8), 0, dp(8), 0)
        }
        typeBadge = TextView(this).apply { textSize = 11f; maxLines = 1; setPadding(dp(8), 0, dp(8), 0) }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(titleView)
            addView(typeBadge)
        }
        topBar.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        counterView = TextView(this)   // penghitung kini ada di typeBadge ("VIDEO · 2/5")
        notesChip = chip("Notes: 0") { Ui.report(this, router.openNotesFor(asset.id)) }
        topBar.addView(notesChip)
        redactChip = iconChip(R.drawable.ic_visibility_off, "Redaksi") { toggleRedact() }
        topBar.addView(redactChip)
        topBar.addView(iconChip(R.drawable.ic_info, "Info berkas") { showInspector() })
        topBar.addView(iconChip(R.drawable.ic_menu_dots_vertical, "Menu lainnya") { showMenu(it) })
        root.addView(topBar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        // ---- panel bawah ----
        bottomPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(10))
        }
        markerText = TextView(this).apply {
            textSize = 15f
            gravity = Gravity.CENTER
            maxLines = 2
            visibility = View.GONE
            setPadding(0, 0, 0, dp(6))
            setOnClickListener { showMarkerList() }
        }
        bottomPanel.addView(markerText)

        waveform = WaveformView(this).apply {
            visibility = View.GONE
            onSeek = { ms -> player.seekTo(ms.toInt()) }
        }
        bottomPanel.addView(waveform, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(64)))

        filmstrip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        filmstripScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            addView(filmstrip)
        }
        bottomPanel.addView(filmstripScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        seekRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        timeCur = TextView(this).apply { textSize = 12f; text = "00:00" }
        timeTotal = TextView(this).apply { textSize = 12f; text = "00:00" }
        seekBar = SeekBar(this).apply {
            max = 1
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        timeCur.text = TimeFormat.clock(progress.toLong())
                        player.seekTo(progress)
                    }
                }
                override fun onStartTrackingTouch(s: SeekBar) { seeking = true }
                override fun onStopTrackingTouch(s: SeekBar) { seeking = false }
            })
        }
        seekRow.addView(timeCur)
        seekRow.addView(seekBar, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        seekRow.addView(timeTotal)
        bottomPanel.addView(seekRow)

        transportRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        transportRow.addView(iconChip(R.drawable.ic_skip_previous, "Sebelumnya") { step(-1) })
        transportRow.addView(chip("−10s") { seekStep(-1) })
        playBtn = iconChip(R.drawable.ic_play, "Putar / jeda") { player.toggle() }
        transportRow.addView(playBtn)
        transportRow.addView(chip("+10s") { seekStep(1) })
        transportRow.addView(iconChip(R.drawable.ic_skip_next, "Berikutnya") { step(1) })
        bottomPanel.addView(transportRow)

        val tools = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        speedBtn = chip("1x") { cycleSpeed() }
        loopBtn = chip(PlayerController.LoopMode.OFF.label) { cycleLoop() }
        abBtn = chip("A-B") { toast(player.markAB()); updateAbLabel() }
        captureBtn = chip("Capture") { captureAt(if (asset.kind == AssetKind.PHOTO) 0L else player.positionMs.toLong()) }
        bookmarkBtn = chip("Bookmark") { addBookmark() }
        tools.addView(speedBtn); tools.addView(loopBtn); tools.addView(abBtn)
        tools.addView(captureBtn); tools.addView(bookmarkBtn)
        tools.addView(chip("Bandingkan") { showCompareChooser() })
        noteBtn = chip("+ Note") { addQuickNote() }
        tools.addView(noteBtn)
        tools.addView(chip("Catatan") { Ui.report(this, router.openNotesFor(asset.id)) })
        val toolScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(tools) }
        bottomPanel.addView(toolScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        root.addView(bottomPanel, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))

        hintView = TextView(this).apply {
            textSize = 22f
            visibility = View.GONE
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(10), dp(18), dp(10))
        }
        root.addView(hintView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))

        // ---- overlay status: Memuat… / Corrupt-Unsupported (dengan jalur keluar) ----
        stateText = TextView(this).apply {
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(20), dp(16), dp(20), dp(8))
        }
        stateActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        stateActions.addView(chip("Buka di aplikasi lain") { openExternal() })
        stateActions.addView(chip("Bagikan") { Ui.report(this, router.handoffToFeature(asset.id, ModuleRouter.HandoffTarget.SHARE)) })
        stateActions.addView(chip("Unduh ulang (DM)") { redownloadViaDm() })
        stateBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            background = scrim(0x000000, 0xCC, dp(16).toFloat())
            setPadding(dp(8), dp(8), dp(8), dp(12))
            addView(stateText)
            addView(stateActions)
        }
        root.addView(stateBox, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))

        setContentView(root)
    }

    private fun scrim(color: Int, alpha: Int, radius: Float = 0f) = GradientDrawable().apply {
        setColor((alpha shl 24) or (color and 0x00FFFFFF))
        cornerRadius = radius
    }

    private fun applyTheme(t: ThemeApplier) {
        val c = t.colors
        val accent = ThemeManager.accentFor("viewer")
        root.setBackgroundColor(c.background)
        topBar.background = scrim(c.surface, 0xE6)
        bottomPanel.background = scrim(c.surface, 0xE6)
        hintView.background = scrim(0x000000, 0xB0, dp(14).toFloat())
        hintView.setTextColor(Color.WHITE)
        titleView.setTextColor(c.onBackground)
        titleView.typeface = t.typeface(ThemeApplier.Slot.DISPLAY)
        counterView.setTextColor(c.muted)
        typeBadge.setTextColor(accent)
        typeBadge.typeface = t.typeface(ThemeApplier.Slot.MONO)
        timeCur.setTextColor(c.muted); timeTotal.setTextColor(c.muted)
        timeCur.typeface = t.typeface(ThemeApplier.Slot.MONO); timeTotal.typeface = t.typeface(ThemeApplier.Slot.MONO)
        markerText.setTextColor(c.accent)
        markerText.typeface = t.typeface(ThemeApplier.Slot.BODY)
        seekBar.progressTintList = ColorStateList.valueOf(accent)
        seekBar.thumbTintList = ColorStateList.valueOf(accent)
        waveform.colorBar = c.muted
        waveform.colorPlayed = accent
        waveform.colorMarker = c.warn
        waveform.invalidate()
        for (ch in chips) {
            ch.background = t.chip()
            ch.setTextColor(t.chipTextColors())
            ch.typeface = t.typeface(ThemeApplier.Slot.BODY)
        }
        playBtn.background = t.buttonPrimary()
        playBtn.setTextColor(c.onPrimary)
        mediaHolder.setBackgroundColor(if (asset.kind == AssetKind.AUDIO) c.background else Color.BLACK)
    }

    private fun toggleControls() = setControls(!controlsVisible)

    private fun setControls(visible: Boolean) {
        controlsVisible = visible
        val v = if (visible) View.VISIBLE else View.GONE
        topBar.visibility = v
        bottomPanel.visibility = v
        main.removeCallbacks(autoHide)
        if (visible) scheduleAutoHide()
    }

    /** Video yang sedang diputar: chrome menyembunyikan diri setelah 3,5 dtk agar layar maksimal. */
    private fun scheduleAutoHide() {
        main.removeCallbacks(autoHide)
        if (playingNow && asset.kind == AssetKind.VIDEO) main.postDelayed(autoHide, 3500)
    }

    private val autoHide = Runnable { if (controlsVisible && playingNow) setControls(false) }

    // ---- overlay status ----
    private fun showState(msg: String, error: Boolean) {
        stateIsError = error
        stateText.text = msg
        stateActions.visibility = if (error) View.VISIBLE else View.GONE
        stateBox.visibility = View.VISIBLE
        main.removeCallbacks(loadTimeout)
        if (!error) main.postDelayed(loadTimeout, 15_000)
    }

    private fun hideState() {
        main.removeCallbacks(loadTimeout)
        stateBox.visibility = View.GONE
    }

    private val loadTimeout = Runnable {
        if (stateBox.visibility == View.VISIBLE && !stateIsError) {
            showState("Terlalu lama memuat. Berkas mungkin rusak atau formatnya tidak didukung.", true)
        }
    }

    private fun openExternal() {
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(asset.uri), asset.mimeType.ifBlank { "*/*" })
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(Intent.createChooser(i, "Buka dengan…"))
        } catch (e: ActivityNotFoundException) {
            toast("Tidak ada aplikasi untuk membuka berkas ini")
        } catch (e: SecurityException) {
            toast("Aplikasi tujuan ditolak sistem")
        }
    }

    /** Jalur cadangan: unduh ulang lewat DownloadManager Android bila sumbernya tautan berkas langsung. */
    private fun redownloadViaDm() {
        val src = asset.sourceUrl?.let { UrlRules.withoutFragment(it) }
        if (src == null || UrlRules.validate(src) != null || !UrlRules.hasDirectFileExtension(src)) {
            toast("Sumber asli bukan tautan berkas langsung — pakai Downloader atau browser")
            return
        }
        try {
            val name = UrlRules.fileNameFor(src)
            val dm = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
            dm.enqueue(
                DownloadManager.Request(Uri.parse(src))
                    .setTitle(name)
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "Vails/$name"),
            )
            toast("Diteruskan ke Download Manager (Download/Vails)")
        } catch (e: Exception) {
            toast("Download Manager gagal: ${e.message}")
        }
    }

    private fun toggleRedact() {
        val on = !GestureZonePrefs.redact(this)
        GestureZonePrefs.setRedact(this, on)
        updateRedactChip()
        flash(if (on) "Redaksi aktif" else "Redaksi mati")
    }

    private fun updateRedactChip() {
        val on = GestureZonePrefs.redact(this)
        redactChip.setIconRes(if (on) R.drawable.ic_visibility_off else R.drawable.ic_visibility)
        redactChip.isSelected = on
    }

    private fun updateTypeBadge() {
        typeBadge.text = asset.kind.name + if (playlist.size > 1) " · ${index + 1}/${playlist.size}" else ""
    }

    private fun refreshNoteBadge() {
        if (!::asset.isInitialized || !::notesChip.isInitialized) return
        val a = asset
        val gen = generation
        try {
            worker.execute {
                val n = Library.notes.countForAsset(a.id)
                runOnUiThread { if (!isDestroyed && gen == generation) notesChip.text = "Notes: $n" }
            }
        } catch (e: java.util.concurrent.RejectedExecutionException) {
            // activity sedang ditutup
        }
    }

    override fun onResume() {
        super.onResume()
        if (::redactChip.isInitialized) updateRedactChip()
        refreshNoteBadge()   // setelah kembali dari Laci Catatan
    }

    private fun flash(text: String) {
        hintView.text = text
        hintView.visibility = View.VISIBLE
        main.removeCallbacks(hideHint)
        main.postDelayed(hideHint, 700)
    }

    private val hideHint = Runnable { hintView.visibility = View.GONE }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    // ------------------------------------------------------------------------------------ memuat aset

    private fun loadAsset(a: MediaAsset, startMs: Int) {
        generation++
        val gen = generation
        player.release()
        player.clearAB()
        player.changeLoopMode(PlayerController.LoopMode.OFF)
        mediaHolder.removeAllViews()
        zoom.resetZoom()
        textureView = null
        photoView = null
        photoBitmap = null
        markers = emptyList()
        lastMarkerIdx = -2
        videoW = 0; videoH = 0
        asset = a
        // Handoff/share lewat router butuh resolver yang mengenal aset sementara (belum ada di indeks).
        router.assetResolver = AssetResolver { id -> if (id == asset.id) asset else Library.index.resolve(id) }

        titleView.text = a.title
        counterView.text = if (playlist.size > 1) "${index + 1}/${playlist.size}" else ""
        updateTypeBadge()
        noteBtn.text = "+ Note"
        updateRedactChip()
        setControls(true)
        showState("Memuat…", false)
        seekBar.progress = 0
        seekBar.max = 1
        timeCur.text = "00:00"
        timeTotal.text = if (a.durationMs > 0) TimeFormat.clock(a.durationMs) else "00:00"
        waveform.peaks = null
        waveform.durationMs = a.durationMs
        waveform.positionMs = 0
        playBtn.setIconRes(R.drawable.ic_play)
        speedBtn.text = fmtSpeed(player.speed)
        loopBtn.text = PlayerController.LoopMode.OFF.label
        updateAbLabel()
        ThemeManager.current.let { applyTheme(it) }

        val timed = a.kind != AssetKind.PHOTO
        seekRow.visibility = if (timed) View.VISIBLE else View.GONE
        transportRow.visibility = if (timed) View.VISIBLE else View.GONE
        speedBtn.visibility = if (timed) View.VISIBLE else View.GONE
        loopBtn.visibility = if (timed) View.VISIBLE else View.GONE
        abBtn.visibility = if (timed) View.VISIBLE else View.GONE
        bookmarkBtn.visibility = if (timed) View.VISIBLE else View.GONE
        captureBtn.text = if (a.kind == AssetKind.PHOTO) "Screenshot" else "Capture"
        captureBtn.visibility = if (a.kind == AssetKind.AUDIO) View.GONE else View.VISIBLE
        waveform.visibility = if (a.kind == AssetKind.AUDIO) View.VISIBLE else View.GONE
        zoom.maxScale = if (a.kind == AssetKind.AUDIO) 1f else 6f
        zoom.zoomEnabled = a.kind != AssetKind.AUDIO

        val uri = Uri.parse(a.uri)
        when (a.kind) {
            AssetKind.VIDEO -> startVideo(uri, startMs)
            AssetKind.AUDIO -> startAudio(a, uri, startMs, gen)
            AssetKind.PHOTO -> startPhoto(uri, gen)
        }
        refreshMarkers()
        refreshFilmstrip()
        refreshNoteBadge()
    }

    private fun startVideo(uri: Uri, startMs: Int) {
        val tv = TextureView(this)
        textureView = tv
        mediaHolder.addView(tv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER))
        var surface: Surface? = null
        tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                surface = Surface(st)
                player.load(uri, surface, startMs)
                applyClip(startMs)
                updateAbLabel()
                player.play()
            }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = Unit
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                player.attachSurface(null)
                surface?.release()
                surface = null
                return true
            }
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
        }
    }

    /** Klip non-destruktif dari MediaAsset: jadikan batas loop A-B dan mulai dari titik masuk. */
    private fun applyClip(startMs: Int) {
        val cin = asset.clipInMs
        val cout = asset.clipOutMs
        if (cin == null && cout == null) return
        player.setClip(cin, cout)
        if (cin != null && startMs == 0) player.seekTo(cin.toInt())
    }

    private fun startAudio(a: MediaAsset, uri: Uri, startMs: Int, gen: Int) {
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        val cover = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; visibility = View.GONE }
        panel.addView(cover, LinearLayout.LayoutParams(dp(220), dp(220)))
        val label = TextView(this).apply {
            text = a.title
            textSize = 18f
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(16), dp(24), 0)
            setTextColor(ThemeManager.current.colors.onBackground)
        }
        panel.addView(label)
        mediaHolder.addView(panel, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER))

        player.load(uri, null, startMs)
        applyClip(startMs)
        updateAbLabel()
        player.play()

        worker.execute {
            val art = MediaProbe.coverArt(this, uri)
            val peaks = WaveformExtractor.extract(this, uri) { gen != generation }
            runOnUiThread {
                if (isDestroyed || gen != generation) return@runOnUiThread
                if (art != null) { cover.setImageBitmap(art); cover.visibility = View.VISIBLE }
                waveform.peaks = peaks
            }
        }
    }

    private fun startPhoto(uri: Uri, gen: Int) {
        val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        photoView = iv
        mediaHolder.addView(iv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        worker.execute {
            val bmp = decodePhoto(uri)
            runOnUiThread {
                if (isDestroyed || gen != generation) return@runOnUiThread
                if (bmp == null) {
                    showState("Gambar tidak bisa dimuat. Berkas mungkin rusak atau formatnya tidak didukung.", true)
                } else {
                    photoBitmap = bmp; iv.setImageBitmap(bmp); hideState()
                }
            }
        }
    }

    private fun decodePhoto(uri: Uri): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / sample > MAX_PHOTO_EDGE) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        val degrees = try {
            contentResolver.openInputStream(uri)?.use { s ->
                when (ExifInterface(s).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        } catch (e: Exception) { 0f }
        if (bmp != null && degrees != 0f) {
            Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(degrees) }, true)
        } else bmp
    } catch (e: Exception) {
        null
    }

    private fun fitVideo() {
        val tv = textureView ?: return
        if (videoW <= 0 || videoH <= 0) return
        val cw = mediaHolder.width
        val ch = mediaHolder.height
        if (cw == 0 || ch == 0) { mediaHolder.post { fitVideo() }; return }
        val s = min(cw / videoW.toFloat(), ch / videoH.toFloat())
        tv.layoutParams = FrameLayout.LayoutParams((videoW * s).toInt(), (videoH * s).toInt(), Gravity.CENTER)
    }

    // ------------------------------------------------------------------------------------ PlayerController.Listener

    override fun onPrepared(durationMs: Int, videoWidth: Int, videoHeight: Int) {
        hideState()
        videoW = videoWidth; videoH = videoHeight
        seekBar.max = max(durationMs, 1)
        timeTotal.text = TimeFormat.clock(durationMs.toLong())
        waveform.durationMs = durationMs.toLong()
        fitVideo()
    }

    override fun onProgress(positionMs: Int) {
        if (asset.kind != AssetKind.PHOTO) {
            val label = "+ Note @ " + TimeFormat.clock(positionMs.toLong())
            if (noteBtn.text != label) noteBtn.text = label
        }
        if (!seeking) {
            seekBar.progress = positionMs
            timeCur.text = TimeFormat.clock(positionMs.toLong())
        }
        waveform.positionMs = positionMs.toLong()
        if (markers.isNotEmpty()) {
            val i = TranscriptMarkers.currentIndex(markers, positionMs.toLong())
            if (i != lastMarkerIdx) {
                lastMarkerIdx = i
                markerText.text = if (i >= 0) markers[i].text else ""
            }
        }
    }

    override fun onPlayingChanged(playing: Boolean) {
        playBtn.setIconRes(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        playingNow = playing
        if (playing) scheduleAutoHide() else if (!controlsVisible) setControls(true)
        root.keepScreenOn = playing && asset.kind == AssetKind.VIDEO
    }

    override fun onSeekComplete(positionMs: Int) {
        if (captureAfterSeek) {
            captureAfterSeek = false
            main.postDelayed({ captureNow(positionMs.toLong()) }, 250)
        }
    }

    override fun onCompleted() {
        playBtn.setIconRes(R.drawable.ic_play)
    }

    override fun onError(message: String) {
        showState("$message\nBerkas mungkin rusak atau formatnya tidak didukung.", true)
    }

    // ------------------------------------------------------------------------------------ kontrol

    private fun fmtSpeed(s: Float) = (if (s == s.toInt().toFloat()) s.toInt().toString() else s.toString()) + "x"

    private fun cycleSpeed() {
        val i = speeds.indexOfFirst { it == player.speed }
        val next = speeds[(i + 1).mod(speeds.size)]
        player.changeSpeed(next)
        speedBtn.text = fmtSpeed(next)
        flash(fmtSpeed(next))
    }

    private fun cycleLoop() {
        val canAb = player.pointA >= 0 && player.pointB > player.pointA
        val next = when (player.loopMode) {
            PlayerController.LoopMode.OFF -> PlayerController.LoopMode.ONE
            PlayerController.LoopMode.ONE -> if (canAb) PlayerController.LoopMode.AB else PlayerController.LoopMode.OFF
            PlayerController.LoopMode.AB -> PlayerController.LoopMode.OFF
        }
        player.changeLoopMode(next)
        loopBtn.text = next.label
        flash(next.label)
    }

    private fun updateAbLabel() {
        abBtn.text = if (player.pointA >= 0 && player.pointB <= player.pointA) "A…" else "A-B"
        abBtn.isSelected = player.pointA >= 0 && player.pointB > player.pointA
        loopBtn.text = player.loopMode.label
    }

    private fun seekStep(dir: Int) {
        val step = GestureZonePrefs.seekStepMs(this)
        player.seekBy(dir * step)
        flash((if (dir < 0) "−" else "+") + (step / 1000) + "s")
    }

    private fun step(delta: Int) {
        if (playlist.size <= 1) { toast("Hanya satu aset di pustaka"); return }
        index = (index + delta).mod(playlist.size)
        loadAsset(playlist[index], 0)
    }

    private fun perform(action: ZoneAction, x: Float, y: Float) {
        val timed = asset.kind != AssetKind.PHOTO
        when (action) {
            ZoneAction.NONE -> Unit
            ZoneAction.SEEK_BACK -> if (timed) seekStep(-1) else step(-1)
            ZoneAction.SEEK_FORWARD -> if (timed) seekStep(1) else step(1)
            ZoneAction.PLAY_PAUSE -> if (timed) player.toggle() else zoom.toggleZoom(x, y)
            ZoneAction.ZOOM_RESET -> { zoom.resetZoom(); flash("Fit") }
            ZoneAction.OPEN_NOTES -> Ui.report(this, router.openNotesFor(asset.id))
            ZoneAction.NEXT_ASSET -> step(1)
        }
    }

    // ------------------------------------------------------------------------------------ capture, bookmark, filmstrip

    /** Dipanggil dari ModuleRouter.captureFrame lewat [requestCapture]. */
    private fun captureAt(positionMs: Long) {
        when (asset.kind) {
            AssetKind.AUDIO -> toast("Audio tidak punya frame; gunakan Bookmark")
            AssetKind.PHOTO -> captureNow(0L)
            AssetKind.VIDEO -> {
                if (positionMs.toInt() == player.positionMs) captureNow(positionMs)
                else { captureAfterSeek = true; player.seekTo(positionMs.toInt()) }
            }
        }
    }

    private fun currentFrameBitmap(): Bitmap? = when (asset.kind) {
        AssetKind.VIDEO -> textureView?.let { tv ->
            if (videoW > 0 && videoH > 0) {
                val s = min(1f, MAX_CAPTURE_EDGE / max(videoW, videoH).toFloat())
                tv.getBitmap(max(1, (videoW * s).toInt()), max(1, (videoH * s).toInt()))
            } else tv.bitmap
        }
        AssetKind.PHOTO -> zoom.snapshot()
        AssetKind.AUDIO -> null
    }

    private fun captureNow(positionMs: Long) {
        val bmp = currentFrameBitmap()
        if (bmp == null) { toast("Tidak ada gambar untuk ditangkap"); return }
        val parent = asset
        worker.execute {
            try {
                FrameCapture.save(this, parent, positionMs, bmp)
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    flash("Tersimpan")
                    refreshFilmstrip()
                }
            } catch (e: Exception) {
                runOnUiThread { toast("Capture gagal: ${e.message}") }
            }
        }
    }

    private fun addBookmark() {
        val parent = asset
        val pos = player.positionMs.toLong()
        worker.execute {
            FrameCapture.bookmark(parent, pos)
            runOnUiThread { if (!isDestroyed) { flash("Bookmark " + TimeFormat.clock(pos)); refreshFilmstrip() } }
        }
    }

    private fun refreshFilmstrip() {
        val a = asset
        val gen = generation
        if (a.kind == AssetKind.PHOTO) { filmstripScroll.visibility = View.GONE; return }
        worker.execute {
            val list = Library.bookmarks.forAsset(a.id)
            val thumbs = list.map { b -> b.thumbPath?.let { p -> if (File(p).exists()) BitmapFactory.decodeFile(p) else null } }
            runOnUiThread {
                if (isDestroyed || gen != generation) return@runOnUiThread
                currentBookmarks = list
                filmstrip.removeAllViews()
                filmstripScroll.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
                val t = ThemeManager.current
                list.forEachIndexed { i, b ->
                    val cell = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL
                        setPadding(dp(4), dp(4), dp(4), dp(4))
                    }
                    val img = ImageView(this).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        val bmp = thumbs[i]
                        if (bmp != null) setImageBitmap(bmp) else setBackgroundColor(t.colors.surfaceHigh)
                    }
                    cell.addView(img, LinearLayout.LayoutParams(dp(96), dp(54)))
                    cell.addView(TextView(this).apply {
                        textSize = 11f
                        setTextColor(t.colors.muted)
                        text = if (b.thumbPath == null) Icons.withPrefix(this, R.drawable.ic_bookmark, TimeFormat.clock(b.positionMs), t.colors.muted) else TimeFormat.clock(b.positionMs)
                        typeface = t.typeface(ThemeApplier.Slot.MONO)
                    })
                    cell.setOnClickListener { player.seekTo(b.positionMs.toInt()) }
                    cell.setOnLongClickListener { confirmDeleteBookmark(b); true }
                    filmstrip.addView(cell)
                }
            }
        }
    }

    private fun confirmDeleteBookmark(b: FrameBookmark) {
        AlertDialog.Builder(this)
            .setTitle("Hapus ${b.label.ifBlank { "bookmark" }}?")
            .setMessage("Gambar capture di folder aplikasi juga ikut dihapus.")
            .setNegativeButton("Batal", null)
            .setPositiveButton("Hapus") { _, _ ->
                worker.execute {
                    Library.bookmarks.remove(b.id)
                    b.captureAssetId?.let { Library.index.remove(it) }
                    runOnUiThread { if (!isDestroyed) refreshFilmstrip() }
                }
            }
            .show()
    }

    // ------------------------------------------------------------------------------------ A/B compare

    private fun showCompareChooser() {
        val withImage = currentBookmarks.filter { it.capturePath != null }
        if (asset.kind == AssetKind.AUDIO) { toast("Bandingkan hanya untuk video/foto"); return }
        if (withImage.isEmpty()) { toast("Ambil minimal satu capture dulu"); return }
        val a = currentFrameBitmap()
        if (a == null) { toast("Frame saat ini belum siap"); return }
        val labels = withImage.map { TimeFormat.clock(it.positionMs) + "  ·  " + it.label }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Bandingkan frame sekarang (A) dengan…")
            .setItems(labels) { _, which ->
                val path = withImage[which].capturePath ?: return@setItems
                worker.execute {
                    val b = decodeFileBounded(path)
                    runOnUiThread {
                        if (isDestroyed) return@runOnUiThread
                        if (b == null) toast("Capture tidak bisa dibaca") else openCompare(a, b)
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun decodeFileBounded(path: String): Bitmap? = try {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, o)
        var s = 1
        while (max(o.outWidth, o.outHeight) / s > MAX_PHOTO_EDGE) s *= 2
        BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = s })
    } catch (e: Exception) { null }

    private fun openCompare(a: Bitmap, b: Bitmap) {
        val dlg = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val frame = FrameLayout(this)
        val cv = CompareView(this).apply { this.a = a; this.b = b }
        frame.addView(cv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(8), dp(8), dp(8), dp(8)) }
        val t = ThemeManager.current
        fun styled(text: String, click: () -> Unit) = TextView(this).apply {
            this.text = text
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = t.chip()
            setTextColor(t.chipTextColors())
            setOnClickListener { click() }
        }
        lateinit var modeBtn: TextView
        modeBtn = styled("Mode: Geser") {
            cv.mode = if (cv.mode == CompareView.Mode.SPLIT) CompareView.Mode.TOGGLE else CompareView.Mode.SPLIT
            modeBtn.text = if (cv.mode == CompareView.Mode.SPLIT) "Mode: Geser" else "Mode: Ketuk A↔B"
        }
        bar.addView(modeBtn)
        bar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        bar.addView(styled("Tutup") { dlg.dismiss() })
        frame.addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        dlg.setContentView(frame)
        dlg.show()
    }

    // ------------------------------------------------------------------------------------ penanda & catatan cepat

    private fun refreshMarkers() {
        val a = asset
        val gen = generation
        if (a.kind == AssetKind.PHOTO) { markerText.visibility = View.GONE; return }
        worker.execute {
            val notes = Library.notes.forAsset(a.id)
            val list = ArrayList<Marker>()
            notes.filter { n -> n.tags.any { it.equals("transcript", true) || it.equals("lyrics", true) } }
                .forEach { list += TranscriptMarkers.parse(it.bodyMd) }
            notes.filter { it.timestampMs != null && it.tags.none { t -> t.equals("transcript", true) || t.equals("lyrics", true) } }
                .forEach { list += Marker(it.timestampMs!!, it.title.ifBlank { "Catatan" }) }
            val sorted = list.sortedBy { it.timeMs }
            runOnUiThread {
                if (isDestroyed || gen != generation) return@runOnUiThread
                markers = sorted
                lastMarkerIdx = -2
                waveform.markersMs = sorted.map { it.timeMs }
                markerText.visibility = if (sorted.isEmpty()) View.GONE else View.VISIBLE
                if (sorted.isNotEmpty()) markerText.text = "Penanda: ${sorted.size} (ketuk untuk daftar)"
            }
        }
    }

    private fun showMarkerList() {
        if (markers.isEmpty()) return
        val items = markers.map { TimeFormat.clock(it.timeMs) + "   " + it.text }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Penanda")
            .setItems(items) { _, i -> player.seekTo(markers[i].timeMs.toInt()) }
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun addQuickNote() {
        val timed = asset.kind != AssetKind.PHOTO
        val pos = if (timed) player.positionMs.toLong() else null
        val input = EditText(this).apply {
            hint = "Baris pertama = judul"
            minLines = 3
            gravity = Gravity.TOP
        }
        AlertDialog.Builder(this)
            .setTitle(if (pos != null) "Catatan @ " + TimeFormat.clock(pos) else "Catatan")
            .setView(input)
            .setNegativeButton("Batal", null)
            .setPositiveButton("Simpan") { _, _ ->
                val text = input.text.toString().trim()
                if (text.isEmpty()) return@setPositiveButton
                val title = text.lineSequence().first().take(80)
                val body = text.lineSequence().drop(1).joinToString("\n").trim()
                val note = MediaNote(
                    noteId = "n-" + UUID.randomUUID().toString().take(8),
                    targetAssetId = asset.id,
                    title = title,
                    bodyMd = body,
                    timestampMs = pos,
                    updatedAt = System.currentTimeMillis(),
                )
                worker.execute {
                    Library.notes.put(note)
                    Library.refreshNoteCount(note.targetAssetId!!)
                    runOnUiThread { if (!isDestroyed) { flash("Catatan tersimpan"); refreshMarkers(); refreshNoteBadge() } }
                }
            }
            .show()
    }

    private fun importTranscript() {
        val input = EditText(this).apply {
            hint = "Tempel lirik/transkrip:\n[00:12.50] baris…\natau\n00:42 baris…"
            minLines = 6
            gravity = Gravity.TOP
        }
        AlertDialog.Builder(this)
            .setTitle("Impor lirik / transkrip")
            .setView(input)
            .setNegativeButton("Batal", null)
            .setPositiveButton("Impor") { _, _ ->
                val text = input.text.toString()
                val parsed = TranscriptMarkers.parse(text)
                if (parsed.isEmpty()) { toast("Tidak ada baris bertanda waktu yang dikenali"); return@setPositiveButton }
                val note = MediaNote(
                    noteId = "n-" + UUID.randomUUID().toString().take(8),
                    targetAssetId = asset.id,
                    title = "Transcript",
                    bodyMd = text,
                    tags = listOf("transcript"),
                    templateId = "transcript",
                    updatedAt = System.currentTimeMillis(),
                )
                worker.execute {
                    Library.notes.put(note)
                    Library.refreshNoteCount(asset.id)
                    runOnUiThread { if (!isDestroyed) { toast("${parsed.size} penanda diimpor"); refreshMarkers() } }
                }
            }
            .show()
    }

    // ------------------------------------------------------------------------------------ menu, inspector, zona

    private fun showInspector() {
        inspector.show(asset, GestureZonePrefs.redact(this)) { GestureZonePrefs.setRedact(this, it) }
    }

    private fun showMenu(anchor: View) {
        val m = PopupMenu(this, anchor)
        m.menu.add(0, 1, 0, "File Inspector")
        m.menu.add(0, 2, 1, "Zona gestur…")
        m.menu.add(0, 3, 2, "Impor lirik/transkrip")
        m.menu.add(0, 4, 3, "Daftar penanda")
        m.menu.add(0, 5, 4, "Kirim ke Converter")
        m.menu.add(0, 6, 5, "Kirim ke Editor")
        m.menu.add(0, 7, 6, "Bagikan berkas")
        m.menu.add(0, 8, 7, "Reset zoom")
        m.menu.add(0, 9, 8, "Laci catatan")
        m.menu.add(0, 10, 9, "Buka di aplikasi lain")
        m.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> showInspector()
                2 -> showZoneSettings()
                3 -> importTranscript()
                4 -> if (markers.isEmpty()) toast("Belum ada penanda") else showMarkerList()
                5 -> Ui.report(this, router.handoffToFeature(asset.id, ModuleRouter.HandoffTarget.CONVERTER))
                6 -> Ui.report(this, router.handoffToFeature(asset.id, ModuleRouter.HandoffTarget.EDITOR))
                7 -> Ui.report(this, router.handoffToFeature(asset.id, ModuleRouter.HandoffTarget.SHARE))
                8 -> zoom.resetZoom()
                9 -> Ui.report(this, router.openNotesFor(asset.id))
                10 -> openExternal()
            }
            true
        }
        m.show()
    }

    private fun showZoneSettings() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        val actions = ZoneAction.values()
        val spinners = HashMap<Zone, Spinner>()
        for (z in Zone.values()) {
            box.addView(TextView(this).apply {
                text = "Ketuk 2× zona " + when (z) { Zone.LEFT -> "kiri"; Zone.CENTER -> "tengah"; Zone.RIGHT -> "kanan" }
                setPadding(0, dp(10), 0, 0)
            })
            val sp = Spinner(this).apply {
                adapter = ArrayAdapter(this@ViewerHost, android.R.layout.simple_spinner_dropdown_item, actions.map { it.label })
                setSelection(actions.indexOf(GestureZonePrefs.get(this@ViewerHost, z)).coerceAtLeast(0))
            }
            spinners[z] = sp
            box.addView(sp)
        }
        box.addView(TextView(this).apply { text = "Lompatan seek"; setPadding(0, dp(10), 0, 0) })
        val choices = GestureZonePrefs.STEP_CHOICES
        val stepSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@ViewerHost, android.R.layout.simple_spinner_dropdown_item, choices.map { "${it / 1000} detik" })
            setSelection(choices.indexOf(GestureZonePrefs.seekStepMs(this@ViewerHost)).coerceAtLeast(0))
        }
        box.addView(stepSpinner)
        AlertDialog.Builder(this)
            .setTitle("Zona gestur satu tangan")
            .setView(box)
            .setNegativeButton("Batal", null)
            .setPositiveButton("Simpan") { _, _ ->
                spinners.forEach { (z, sp) -> GestureZonePrefs.set(this, z, actions[sp.selectedItemPosition]) }
                GestureZonePrefs.setSeekStepMs(this, choices[stepSpinner.selectedItemPosition])
                toast("Zona gestur disimpan")
            }
            .show()
    }

    companion object {
        private const val MAX_PHOTO_EDGE = 2560
        private const val MAX_CAPTURE_EDGE = 1920f

        @Volatile
        private var active: WeakReference<ViewerHost>? = null

        /**
         * Titik masuk untuk ModuleRouter.captureFrame (lewat ViewerEntry). Hanya bekerja bila aset itu sedang
         * terbuka di Viewer; selain itu Failure yang jelas.
         */
        fun requestCapture(assetId: String?, positionMs: Long): ModuleResult {
            val host = active?.get() ?: return ModuleResult.Failure("Viewer belum terbuka — buka aset dulu")
            if (assetId != null && host.asset.id != assetId) {
                return ModuleResult.Failure("Aset ini tidak sedang dibuka di Viewer")
            }
            host.runOnUiThread { host.captureAt(positionMs) }
            return ModuleResult.Success("Capture diminta")
        }
    }
}
