package com.vails.core.viewer

import android.app.Activity
import com.vails.core.ui.VailsDialog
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
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.SurfaceTexture
import android.graphics.drawable.GradientDrawable
import android.media.ExifInterface
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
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
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import com.vails.contract.AssetKind
import com.vails.contract.AssetResolver
import com.vails.contract.MediaAsset
import com.vails.contract.MediaNote
import com.vails.contract.ModuleResult
import com.vails.contract.ModuleRouter
import com.vails.contract.TimeFormat
import com.vails.core.R
import com.vails.core.ui.VailsSheet
import com.vails.core.downloader.ui.ActionSheet
import com.vails.core.downloader.ui.Action
import com.vails.core.RouterPrefs
import com.vails.core.ui.IconChip
import com.vails.core.ui.Icons
import com.vails.core.library.FrameBookmark
import com.vails.core.downloader.UrlRules
import com.vails.core.library.Library
import com.vails.core.notes.NoteGraph
import com.vails.core.notes.NoteTemplate
import com.vails.core.notes.NoteTemplates
import com.vails.core.viewer.sheet.InspectorSheet
import com.vails.core.viewer.sheet.NotesSheet
import com.vails.core.viewer.sheet.TranscriptRow
import com.vails.core.viewer.sheet.TranscriptSheet
import com.vails.core.viewer.stage.AudioStage
import com.vails.core.viewer.stage.DockChip
import com.vails.core.viewer.stage.PhotoStage
import com.vails.core.viewer.stage.PinnedNote
import com.vails.core.viewer.stage.StageAction
import com.vails.core.viewer.stage.StageContext
import com.vails.core.viewer.stage.StageInfo
import com.vails.core.viewer.stage.StageRenderer
import com.vails.core.viewer.stage.StageState
import com.vails.core.viewer.stage.VideoStage
import com.vails.core.theme.ModuleAccentPrefs
import com.vails.core.theme.ThemeApplier
import com.vails.core.theme.ThemeManager
import com.vails.core.ui.Ui
import com.vails.core.viewer.chrome.ChromeController
import com.vails.core.library.ViewerQueue
import com.vails.core.viewer.glass.GlassBackdrop
import com.vails.core.viewer.glass.GlassStyle
import java.io.File
import java.lang.ref.WeakReference
import java.util.UUID
import com.vails.core.recovery.Recovery
import kotlin.math.abs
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
    override fun attachBaseContext(base: android.content.Context) =
        super.attachBaseContext(com.vails.core.ui.AppTools.scaled(base))


    private val main = Handler(Looper.getMainLooper())
    private val worker = com.vails.contract.GuardedExecutor("viewer")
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
    private lateinit var microPill: LinearLayout
    private lateinit var pillMark: ImageView
    private lateinit var bottomHost: LinearLayout
    private lateinit var bottomPanel: LinearLayout
    private lateinit var grabberRow: FrameLayout
    private lateinit var grabber: View
    private lateinit var toolScroll: HorizontalScrollView
    private lateinit var toolsRow: LinearLayout
    private lateinit var fitChip: TextView
    private lateinit var flashView: View
    private lateinit var chrome: ChromeController
    private lateinit var backdrop: GlassBackdrop
    private var dockExpanded = false
    private var filmstripHasItems = false
    private var noteCount = 0
    private var insetL = 0
    private var insetT = 0
    private var insetR = 0
    private var insetB = 0
    private lateinit var titleView: TextView
    private lateinit var counterView: TextView
    private lateinit var hintView: TextView
    private lateinit var typeBadge: TextView
    private lateinit var notesChip: TextView
    private lateinit var redactChip: IconChip
    private lateinit var stateBox: LinearLayout
    private lateinit var stateText: TextView
    private lateinit var stateActions: LinearLayout
    private var stateIsError = false
    private var playingNow = false
    private lateinit var markerText: TextView
    private lateinit var waveform: WaveformView
    private lateinit var transcriptSheet: TranscriptSheet
    private var transcriptRows: List<TranscriptRow> = emptyList()
    private lateinit var filmstripScroll: HorizontalScrollView
    private lateinit var filmstrip: LinearLayout
    private lateinit var seekBar: MarkerSeekBar
    private lateinit var notesSheet: NotesSheet
    private lateinit var inspectorSheet: InspectorSheet
    private lateinit var radar: RadarView
    private var compareView: CompareView? = null
    private var comparing = false
    private var radarTouching = false
    private lateinit var timeCur: TextView
    private lateinit var timeTotal: TextView
    private lateinit var transportRow: LinearLayout
    private lateinit var muteBtn: IconChip
    private lateinit var seekRow: LinearLayout
    private lateinit var playBtn: IconChip
    private val chips = ArrayList<TextView>()

    // ---- stage renderer (tahap 7) ----
    private var renderer: StageRenderer? = null
    private var lastState: StageState? = null
    private var lastZoomed = false
    private var pendingStartMs = 0
    private val dockViews = HashMap<String, View>()
    private val dockRingIds = HashSet<String>()
    private var dockOrder: List<String> = emptyList()
    private var pinnedNotes: List<MediaNote> = emptyList()
    private var noteMarkerTimes: List<Long> = emptyList()

    private var seeking = false
    private var captureAfterSeek = false

    private var markers: List<Marker> = emptyList()
    private var lastMarkerIdx = -2
    private var currentBookmarks: List<FrameBookmark> = emptyList()
    private val speeds = floatArrayOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 2.5f, 3f)
    private val inspector by lazy { FileInspector(this) }

    // ------------------------------------------------------------------------------------ lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        active = WeakReference(this)
        router = ModuleRouter(this, RouterPrefs.load(this))
        player = PlayerController(this, this)
        // Gagal/diisolasi: tutup; onDestroy tetap melepas pemutar & worker.
        Recovery.enter(this, "viewer") { openStartAsset(savedInstanceState) }
    }

    private fun openStartAsset(savedInstanceState: Bundle?) {
        val startAsset = resolveStartAsset()
        if (startAsset == null) {
            com.vails.core.ui.VailsToast.show(this, "Berkas tidak ditemukan")
            finish()
            return
        }
        val request = ViewerQueue.take(startAsset.id)
        buildPlaylist(startAsset, request?.ids)
        buildUi()
        installStageWindow()
        ThemeManager.bind(this, root) { t -> applyTheme(t) }
        applySecure()
        loadAsset(asset, intent.getLongExtra(com.vails.core.viewer.ViewerEntry.EXTRA_POSITION_MS, 0L).toInt())
        val preview = StageTransition.take(startAsset.id)
        if (savedInstanceState == null && preview != null) installSharedStage(startAsset.id, preview)
        else if (savedInstanceState == null && request != null) enterFrom(request.originX, request.originY)
    }

    /** Stage "tumbuh" dari kartu yang diketuk. Durasi ikut skala animasi sistem. */
    private fun enterFrom(x: Float, y: Float) {
        root.alpha = 0f
        root.post {
            root.pivotX = x
            root.pivotY = y
            root.scaleX = 0.82f
            root.scaleY = 0.82f
            root.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(240)
                .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        }
    }

    private var ghost: android.widget.ImageView? = null
    private var ghostAssetId: String? = null
    private var returningShared = false
    private val hideGhost = Runnable {
        ghost?.animate()?.alpha(0f)?.setDuration(160)?.withEndAction { ghost?.visibility = View.GONE }?.start()
    }

    /** Salinan thumbnail di atas media: membesar dari album, lalu memudar. */
    private fun installSharedStage(assetId: String, preview: Bitmap) {
        val image = android.widget.ImageView(this).apply {
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            setImageBitmap(preview)
            transitionName = StageTransition.name(assetId)
        }
        root.addView(image, root.indexOfChild(zoom) + 1, FrameLayout.LayoutParams(-1, -1))
        ghost = image
        ghostAssetId = assetId
        fun motion() = android.transition.TransitionSet()
            .addTransition(android.transition.ChangeBounds())
            .addTransition(android.transition.ChangeTransform())
            .addTransition(android.transition.ChangeImageTransform())
            .setDuration(280)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
        window.sharedElementEnterTransition = motion()
        window.sharedElementReturnTransition = motion()
        // Latar meredup/terang bertahap saat masuk dan kembali.
        window.enterTransition = android.transition.Fade().setDuration(280)
        window.returnTransition = android.transition.Fade().setDuration(220)
        window.transitionBackgroundFadeDuration = 280L
        main.postDelayed(hideGhost, 450)
    }

    /** Menyusut kembali hanya bila aset masih sama dengan yang dibuka dari album. */
    override fun finishAfterTransition() {
        val image = ghost
        if (image == null || asset.id != ghostAssetId || comparing) {
            finish()
            return
        }
        main.removeCallbacks(hideGhost)
        image.animate().cancel()
        image.alpha = 1f
        image.visibility = View.VISIBLE
        if (isZoomed) zoom.resetZoom()
        returningShared = true
        super.finishAfterTransition()
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        if (!returningShared) overridePendingTransition(android.R.anim.fade_in, com.vails.core.R.anim.vails_stage_out)
    }

    private val isZoomed get() = ::zoom.isInitialized && zoom.scale > 1.05f

    private fun resolveStartAsset(): MediaAsset? {
        val id = intent.getStringExtra(ViewerEntry.EXTRA_ASSET_ID)
        if (id != null) Library.index.resolve(id)?.let { return it }
        val data = intent.data ?: return null
        return AssetFactory.fromUri(this, data)
    }

    private fun buildPlaylist(start: MediaAsset, order: List<String>?) {
        val library = Library.index.all().map { it.asset }.filterNot { Library.trash.contains(it.id) }
        val byId = library.associateBy { it.id }
        val all = order?.mapNotNull { byId[it] } ?: library
        val idx = all.indexOfFirst { it.id == start.id }
        if (idx >= 0) {
            playlist = all; index = idx; asset = all[idx]
        } else {
            playlist = listOf(start); index = 0; asset = start
        }
    }

    override fun onPause() {
        saveResume()
        if (!inPip() && !keepBackground()) player.pause()
        super.onPause()
    }

    override fun onStop() {
        if (!keepBackground()) player.pause() // jendela PiP ditutup atau layar mati; audio boleh lanjut di latar
        saveResume()
        super.onStop()
    }

    /** Audio yang sedang diputar dan pengguna mengizinkan latar: jangan dijeda saat Activity tidak tampil. */
    private fun bgAudioEnabled() = getSharedPreferences(PREFS_GLASS, MODE_PRIVATE).getBoolean(KEY_BG_AUDIO, true)
    private fun keepBackground() = ::asset.isInitialized && asset.kind == AssetKind.AUDIO && player.isPlaying && bgAudioEnabled()

    private val bgController = object : BackgroundBridge.Controller {
        override val eligible: Boolean get() = ::asset.isInitialized && asset.kind == AssetKind.AUDIO && bgAudioEnabled()
        override val title: String get() = if (::asset.isInitialized && !GestureZonePrefs.redact(this@ViewerHost)) asset.title else "Media Vails"
        override val isPlaying: Boolean get() = player.isPlaying
        override val positionMs: Long get() = player.positionMs.toLong()
        override val durationMs: Long get() = player.durationMs.toLong()
        override fun play() = player.play()
        override fun pause() = player.pause()
        override fun seekTo(ms: Long) = player.seekTo(ms.toInt())
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= 26) pipControls?.stop()
        if (BackgroundBridge.controller === bgController) {
            BackgroundBridge.controller = null
            AudioPlaybackService.stop(this)
        }
        generation++
        main.removeCallbacksAndMessages(null)
        if (::chrome.isInitialized) chrome.release()
        if (::backdrop.isInitialized) backdrop.release()
        player.release()
        worker.shutdownNow()
        if (active?.get() === this) active = null
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (::inspectorSheet.isInitialized && inspectorSheet.isOpen) inspectorSheet.close()
        else if (::notesSheet.isInitialized && notesSheet.isOpen) notesSheet.close()
        else if (::transcriptSheet.isInitialized && transcriptSheet.isOpen) transcriptSheet.close()
        else if (comparing) closeCompare()
        else if (isZoomed) zoom.animateReset()
        else super.onBackPressed()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        mediaHolder.post { renderer?.onLayoutChanged(); notesSheet.relayout(); inspectorSheet.relayout() }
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
        val match = ViewGroup.LayoutParams.MATCH_PARENT
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT

        // ---- stage: konten penuh layar, chrome hanya overlay ----
        mediaHolder = FrameLayout(this)
        zoom = ZoomLayout(this).apply {
            addView(mediaHolder, FrameLayout.LayoutParams(match, match))
            onSingleTap = { onStageTap() }
            // Saat di-zoom, ketuk ganda hanya kembali ke Fit (tanpa lompat waktu / aksi zona).
            onDoubleTap = { zone, x, y ->
                if (isZoomed) animateReset() else if (SwipeGestures.on(this@ViewerHost, SwipeGestures.DOUBLE_TAP)) perform(GestureZonePrefs.get(this@ViewerHost, zone), x, y)
            }
            onZoomChanged = { s -> handleZoomChanged(s) }
            // Tekan lama: mode imersif (ChromeController menyembunyikan kontrol dan bar sistem).
            val swipes by lazy { SwipeGestures(this@ViewerHost, player) { flash(it) } }
            onSwipe = { x, y, dx, dy -> if (asset.kind == AssetKind.VIDEO) swipes.move(x, y, dx, dy, width, height) }
            onSwipeEnd = { apply -> if (asset.kind == AssetKind.VIDEO) swipes.end(apply) }
            onLongPress = onLongPress@{
                if (!SwipeGestures.on(this@ViewerHost, SwipeGestures.LONG_PRESS)) return@onLongPress
                performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                if (chrome.visible) chrome.hide() else chrome.poke()
            }
        }
        root.addView(zoom, FrameLayout.LayoutParams(match, match))

        // kilat putih saat Capture (120ms)
        flashView = View(this).apply {
            setBackgroundColor(Color.WHITE)
            alpha = 0f
            visibility = View.GONE
        }
        root.addView(flashView, FrameLayout.LayoutParams(match, match))

        // ---- micro-pill atas: [V] | TIPE n/total | [catatan n] | [redact] ----
        microPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(8), 0)
            elevation = dp(8).toFloat()
        }
        pillMark = ImageView(this).apply {
            setImageResource(R.drawable.ic_vails_v_mark)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(6), dp(13), dp(6), dp(13))
            contentDescription = "Menu Viewer"
            setOnClickListener { v -> showMenu(v) }
        }
        val backButton = ImageView(this).apply {
            setImageResource(R.drawable.ic_line_back)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = "Kembali"
            setOnClickListener { finishAfterTransition() }
        }
        microPill.addView(backButton, LinearLayout.LayoutParams(dp(44), dp(48)))
        microPill.addView(pillMark, LinearLayout.LayoutParams(dp(44), dp(48)))
        typeBadge = TextView(this).apply {
            textSize = 12f
            maxLines = 1
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setPadding(dp(8), 0, dp(8), 0)
            contentDescription = "Daftar playlist"
            setOnClickListener { showPlaylist() }
        }
        microPill.addView(typeBadge, LinearLayout.LayoutParams(wrap, dp(48)))
        counterView = TextView(this)   // tidak dipasang; penghitung ada di typeBadge ("VIDEO · 2/5")
        notesChip = TextView(this).apply {
            textSize = 12f
            gravity = Gravity.CENTER
            minWidth = dp(48)
            setPadding(dp(6), 0, dp(6), 0)
            contentDescription = "Catatan"
            setOnClickListener { notesSheet.toggle() }
        }
        microPill.addView(notesChip, LinearLayout.LayoutParams(wrap, dp(48)))
        redactChip = IconChip(this).apply {
            setIconRes(R.drawable.ic_visibility_off, "Redaksi")
            gravity = Gravity.CENTER
            setOnClickListener { toggleRedact() }
            setOnLongClickListener { toast("Redaksi: samarkan judul, thumbnail, dan path berkas"); true }
        }
        microPill.addView(redactChip, LinearLayout.LayoutParams(dp(48), dp(48)))
        // tinggi sentuh 48dp; kaca terlihat 40dp (InsetDrawable 4dp atas/bawah di applyTheme)
        root.addView(microPill, FrameLayout.LayoutParams(wrap, dp(48), Gravity.TOP or Gravity.CENTER_HORIZONTAL))

        // judul berkas: muncul 2 detik di bawah pill saat aset berganti (tidak tampil saat Redact)
        titleView = TextView(this).apply {
            textSize = 13f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            maxWidth = resources.displayMetrics.widthPixels - dp(48)
            setPadding(dp(14), dp(6), dp(14), dp(6))
            visibility = View.GONE
        }
        root.addView(titleView, FrameLayout.LayoutParams(wrap, wrap, Gravity.TOP or Gravity.CENTER_HORIZONTAL))

        // corner zoom radar (foto, muncul saat zoom > 1.2×)
        radar = RadarView(this).apply {
            visibility = View.GONE
            elevation = dp(8).toFloat()
            contentDescription = "Radar zoom"
            onPan = { fx, fy -> zoom.centerOn(fx, fy) }
            onTouching = { touching -> radarTouching = touching; if (!touching) scheduleRadarHide() }
        }
        root.addView(radar, FrameLayout.LayoutParams(dp(72), dp(72), Gravity.TOP or Gravity.START))

        // ---- dock kaca bawah (chip Fit di atasnya) ----
        bottomHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fitChip = TextView(this).apply {
            textSize = 12f
            gravity = Gravity.CENTER
            minHeight = dp(40)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            visibility = View.GONE
            contentDescription = "Kembali ke Fit"
            setOnClickListener { zoom.animateReset(); flash("Fit") }
            chips += this
        }
        bottomHost.addView(fitChip, LinearLayout.LayoutParams(wrap, wrap).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(8)
        })

        // lembar transkrip & hook (audio): melayang tepat di atas dock, default tertutup
        transcriptSheet = TranscriptSheet(this, object : TranscriptSheet.Host {
            override fun editTranscript() = editLyrics()
            override fun seekTo(ms: Long) = player.seekTo(ms.toInt())
            override fun onSheetChanged(open: Boolean) { chrome.poke() }
        })
        bottomHost.addView(transcriptSheet.view, LinearLayout.LayoutParams(match, wrap).apply { bottomMargin = dp(8) })

        bottomPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(4), dp(12), dp(12))
            elevation = dp(12).toFloat()
        }
        grabber = View(this)
        grabberRow = FrameLayout(this).apply {
            contentDescription = "Perluas atau ciutkan kontrol"
            addView(grabber, FrameLayout.LayoutParams(dp(32), dp(4), Gravity.CENTER))
            setOnTouchListener(grabberTouch())
        }
        bottomPanel.addView(grabberRow, LinearLayout.LayoutParams(match, dp(24)))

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
            onSeekBy = { d -> player.seekBy(d) }
            onAbChange = { a, b -> player.setAB(a.toInt(), b.toInt()); updateAbLabel(); chrome.poke() }
        }
        bottomPanel.addView(waveform, LinearLayout.LayoutParams(match, dp(64)))

        filmstrip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        filmstripScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            addView(filmstrip)
        }
        bottomPanel.addView(filmstripScroll, LinearLayout.LayoutParams(match, wrap))

        seekRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        timeCur = TextView(this).apply { textSize = 12f; text = "00:00" }
        timeTotal = TextView(this).apply { textSize = 12f; text = "00:00" }
        seekBar = MarkerSeekBar(this).apply {
            max = 1
            onMarkerTap = { ms -> player.seekTo(ms.toInt()); notesSheet.open() }
            onSeekBy = { d -> player.seekBy(d) }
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
        seekRow.addView(seekBar, LinearLayout.LayoutParams(0, wrap, 1f))
        seekRow.addView(timeTotal)
        bottomPanel.addView(seekRow)

        transportRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        playBtn = iconChip(R.drawable.ic_play, "Putar / jeda") { player.toggle() }
        muteBtn = iconChip(R.drawable.ic_line_volume_on, "Bisukan") {
            player.setMuted(!player.muted)
            renderMute()
            chrome.poke()
        }
        listOf(
            muteBtn,
            iconChip(R.drawable.ic_skip_previous, "Sebelumnya") { step(-1) },
            iconChip(R.drawable.ic_line_rewind, "Mundur") { seekStep(-1) },
            playBtn,
            iconChip(R.drawable.ic_line_forward, "Maju") { seekStep(1) },
            iconChip(R.drawable.ic_skip_next, "Berikutnya") { step(1) },
            iconChip(R.drawable.ic_line_more, "Kontrol lanjutan") { setDockExpanded(!dockExpanded) },
        ).forEach { button ->
            transportRow.addView(button, LinearLayout.LayoutParams(0, dp(52), 1f).apply { marginStart = dp(2); marginEnd = dp(2) })
        }
        bottomPanel.addView(transportRow)

        // baris alat: chip dibangun dari DockSpec renderer aktif (lihat applyDockMode)
        toolsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        toolScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(toolsRow) }
        bottomPanel.addView(toolScroll, LinearLayout.LayoutParams(match, wrap))

        bottomHost.addView(bottomPanel, LinearLayout.LayoutParams(match, wrap))
        root.addView(bottomHost, FrameLayout.LayoutParams(match, wrap, Gravity.BOTTOM))

        notesSheet = NotesSheet(this, sheetHost)
        root.addView(notesSheet.view, FrameLayout.LayoutParams(match, wrap, Gravity.BOTTOM))
        inspectorSheet = InspectorSheet(this, object : InspectorSheet.Host {
            override fun onSheetChanged(open: Boolean) { chrome.poke() }
        })
        root.addView(inspectorSheet.view, FrameLayout.LayoutParams(match, wrap, Gravity.BOTTOM))

        hintView = TextView(this).apply {
            textSize = 22f
            visibility = View.GONE
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(10), dp(18), dp(10))
        }
        root.addView(hintView, FrameLayout.LayoutParams(wrap, wrap, Gravity.CENTER))

        // ---- kartu status kaca: Memuat… / Error (dengan jalur keluar) ----
        stateText = TextView(this).apply {
            textSize = 15f
            gravity = Gravity.CENTER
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
        root.addView(stateBox, FrameLayout.LayoutParams(wrap, wrap, Gravity.CENTER))

        // blur latar sungguhan (§2.2): salinan stage yang dikaburkan di belakang pill & dock (API ≥ 31)
        backdrop = GlassBackdrop(this, root, zoom, mediaHolder) { renderer?.captureFrame(BACKDROP_FRAME_EDGE) }.also { b ->
            b.isActive = {
                blurEnabled() && !isDestroyed && stateBox.visibility != View.VISIBLE &&
                    !(asset.kind == AssetKind.VIDEO && playingNow)
            }
            b.attach(microPill, 4, bottomPanel)
        }
        microPill.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or2, ob -> if (r - l != or2 - ol || b - t != ob - ot) backdrop.request() }
        bottomPanel.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or2, ob -> if (r - l != or2 - ol || b - t != ob - ot) backdrop.request() }

        chrome = ChromeController(this, listOf(microPill, bottomHost) + backdrop.views).also {
            it.policy = { chromePolicy() }
            it.slides = mapOf<View, Float>(microPill to -dp(8).toFloat(), bottomHost to dp(12).toFloat())
            it.onVisibilityChanged = { shown ->
                applyImmersive(!shown)
                if (shown) backdrop.request()
            }
        }

        // urutan fokus TalkBack (§9): pill → stage → dock
        if (zoom.id == View.NO_ID) zoom.id = View.generateViewId()
        if (bottomHost.id == View.NO_ID) bottomHost.id = View.generateViewId()
        zoom.contentDescription = "Panggung media"
        microPill.accessibilityTraversalBefore = zoom.id
        zoom.accessibilityTraversalBefore = bottomHost.id

        setContentView(root)
    }

    /** Stage layar penuh di bawah bilah sistem; margin panel melayang = 12dp + inset sistem. */
    @Suppress("DEPRECATION")
    private fun installStageWindow() {
        window.decorView.systemUiVisibility = window.decorView.systemUiVisibility or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        root.setOnApplyWindowInsetsListener { _, ins ->
            insetL = max(ins.systemWindowInsetLeft, ins.stableInsetLeft)
            insetT = max(ins.systemWindowInsetTop, ins.stableInsetTop)
            insetR = max(ins.systemWindowInsetRight, ins.stableInsetRight)
            insetB = max(ins.systemWindowInsetBottom, ins.stableInsetBottom)
            applyInsets()
            ins
        }
        applyInsets()
        root.requestApplyInsets()
    }

    private fun applyInsets() {
        val m = dp(12)
        (microPill.layoutParams as FrameLayout.LayoutParams).let { it.topMargin = insetT + m - dp(4); microPill.layoutParams = it }
        (titleView.layoutParams as FrameLayout.LayoutParams).let { it.topMargin = insetT + m + dp(40) + dp(8); titleView.layoutParams = it }
        notesSheet.setInsets(insetL, insetT, insetR, insetB)
        inspectorSheet.setInsets(insetL, insetT, insetR, insetB)
        (radar.layoutParams as FrameLayout.LayoutParams).let {
            val end = getSharedPreferences(PREFS_GLASS, MODE_PRIVATE).getBoolean(KEY_RADAR_END, false)
            it.gravity = Gravity.TOP or (if (end) Gravity.END else Gravity.START)
            it.topMargin = insetT + m + dp(40) + dp(12)
            it.leftMargin = if (end) 0 else insetL + m
            it.rightMargin = if (end) insetR + m else 0
            radar.layoutParams = it
        }
        (bottomHost.layoutParams as FrameLayout.LayoutParams).let {
            it.leftMargin = insetL + m; it.rightMargin = insetR + m; it.bottomMargin = insetB + m
            bottomHost.layoutParams = it
        }
    }

    /** Chrome hilang = status/nav bar ikut imersif; stage tidak bergeser karena layout sudah di bawah bilah. */
    @Suppress("DEPRECATION")
    private fun applyImmersive(on: Boolean) {
        val d = window.decorView
        val mask = View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        d.systemUiVisibility = if (on) d.systemUiVisibility or mask else d.systemUiVisibility and mask.inv()
    }

    /** Geser gagang ke atas = lengkap, ke bawah = ringkas, ketuk = ganti. */
    private fun grabberTouch(): View.OnTouchListener {
        var downY = 0f
        return View.OnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> downY = e.rawY
                MotionEvent.ACTION_UP -> {
                    val dy = e.rawY - downY
                    when {
                        dy < -dp(24) -> setDockExpanded(true)
                        dy > dp(24) -> setDockExpanded(false)
                        abs(dy) < dp(8) -> setDockExpanded(!dockExpanded)
                    }
                }
            }
            true
        }
    }

    private fun renderMute() {
        muteBtn.setIconRes(if (player.muted) R.drawable.ic_line_volume_off else R.drawable.ic_line_volume_on)
        muteBtn.contentDescription = if (player.muted) "Bunyikan" else "Bisukan"
    }

    private fun setDockExpanded(expanded: Boolean) {
        android.transition.TransitionManager.beginDelayedTransition(bottomPanel)
        dockExpanded = expanded
        getSharedPreferences(PREFS_GLASS, MODE_PRIVATE).edit().putBoolean(KEY_DOCK + asset.kind.name, expanded).apply()
        applyDockMode()
        chrome.poke()
    }

    /**
     * Dock mengikuti [com.vails.core.viewer.stage.DockSpec] renderer aktif (§3.2). Ringkas: seekbar + transport;
     * lengkap: + filmstrip + baris alat; foto: hanya baris alat; Comparing: Mode, Tukar A/B, Snapshot, Tutup.
     */
    private fun applyDockMode() {
        val r = renderer ?: return
        if (!::toolsRow.isInitialized) return
        val spec = r.buildDock(dockExpanded)
        val full = spec.expandable && dockExpanded
        grabberRow.visibility = if (spec.expandable) View.VISIBLE else View.GONE
        seekRow.visibility = if (spec.showSeek) View.VISIBLE else View.GONE
        transportRow.visibility = if (spec.showTransport) View.VISIBLE else View.GONE
        waveform.visibility = if (spec.showWaveform) View.VISIBLE else View.GONE
        filmstripScroll.visibility = if (spec.showFilmstrip && filmstripHasItems) View.VISIBLE else View.GONE
        toolScroll.visibility = if (spec.chips.isEmpty()) View.GONE else View.VISIBLE
        grabberRow.contentDescription = if (full) "Ciutkan kontrol" else "Perluas kontrol"
        renderDockChips(spec.chips)
        renderMute()
    }

    private fun renderDockChips(list: List<DockChip>) {
        val ids = list.map { it.id }
        if (ids != dockOrder) {
            toolsRow.removeAllViews()
            for (c in list) {
                val v = dockView(c)
                (v.parent as? ViewGroup)?.removeView(v)
                toolsRow.addView(v)
            }
            dockOrder = ids
        }
        for (c in list) dockViews[c.id]?.let { bindDockChip(it, c) }
    }

    private fun dockView(c: DockChip): View = dockViews.getOrPut(c.id) {
        val ring = c.style == DockChip.Style.RING
        val v: View = if (ring) {
            dockRingIds += c.id
            IconChip(this).apply {
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(56), dp(56)).apply { setMargins(dp(6), 0, dp(6), 0) }
            }
        } else {
            TextView(this).apply {
                textSize = 13f
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(8), dp(12), dp(8))
                minWidth = dp(48)   // area sentuh minimal 48dp
                minHeight = dp(48)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { setMargins(dp(3), 0, dp(3), 0) }
            }
        }
        styleDockView(c.id, v)
        v
    }

    private fun bindDockChip(v: View, c: DockChip) {
        v.isEnabled = c.enabled
        v.alpha = if (c.enabled) 1f else 0.4f
        v.isSelected = c.selected
        v.contentDescription = c.description ?: c.label
        v.setOnClickListener { c.onClick() }
        val longClick = c.onLongClick
        if (longClick != null) v.setOnLongClickListener { longClick(); true } else v.setOnLongClickListener(null)
        if (v is IconChip) {
            c.iconRes?.let { v.setIconRes(it, c.description ?: "") }
        } else if (v is TextView) {
            val icon = c.iconRes
            val label = c.label ?: ""
            val text: CharSequence = if (icon != null && label.isNotEmpty()) Icons.withPrefix(v, icon, label, v.currentTextColor) else label
            if (v.text.toString() != text.toString()) v.text = text
        }
    }

    private fun styleDockView(id: String, v: View) {
        val t = ThemeManager.current
        if (v !is TextView) return
        if (id in dockRingIds) {
            v.background = GlassStyle.ring(t, accentColor(t.colors))
            v.setTextColor(t.colors.onBackground)
        } else {
            v.background = t.chip()
            v.setTextColor(t.chipTextColors())
            v.typeface = t.typeface(ThemeApplier.Slot.BODY)
        }
    }

    private fun restyleDock() {
        for ((id, v) in dockViews) styleDockView(id, v)
    }

    private fun chromePolicy(): ChromeController.Idle = when {
        stateBox.visibility == View.VISIBLE -> ChromeController.Idle.NONE        // memuat / error: selalu tampil
        notesSheet.isOpen -> ChromeController.Idle.NONE                          // sheet terbuka: chrome tertahan
        inspectorSheet.isOpen -> ChromeController.Idle.NONE
        ::transcriptSheet.isInitialized && transcriptSheet.isOpen -> ChromeController.Idle.NONE
        asset.kind == AssetKind.AUDIO -> ChromeController.Idle.DIM               // audio: redup, tidak hilang
        asset.kind == AssetKind.VIDEO && playingNow -> ChromeController.Idle.HIDE
        else -> ChromeController.Idle.NONE                                       // jeda/selesai/foto: tetap
    }

    private fun onStageTap() {
        when (asset.kind) {
            AssetKind.PHOTO -> chrome.toggle()
            AssetKind.VIDEO ->
                if (chrome.visible && playingNow && stateBox.visibility != View.VISIBLE) chrome.hide() else chrome.poke()
            AssetKind.AUDIO -> chrome.poke()
        }
    }

    private fun handleZoomChanged(s: Float) {
        if (!::fitChip.isInitialized) return
        val zoomed = s > 1.05f
        fitChip.visibility = if (zoomed && asset.kind == AssetKind.VIDEO) View.VISIBLE else View.GONE
        if (zoomed) fitChip.text = "Fit · " + (s * 100).toInt() + "%"
        if (::backdrop.isInitialized) backdrop.onStageMoved()
        guardEdges(zoomed)
        if (zoomed != lastZoomed) {
            lastZoomed = zoomed
            applyDockMode()   // tombol Fit (foto) aktif hanya saat zoom ≠ fit
            notifyState()
        }
        updateRadar(s)
    }

    /** Saat zoom, geser dari tepi menggeser gambar, bukan memicu gestur "kembali" (sistem membatasi 200dp per tepi). */
    private fun guardEdges(on: Boolean) {
        if (android.os.Build.VERSION.SDK_INT < 29) return
        val band = (200 * resources.displayMetrics.density).toInt().coerceAtMost(zoom.height)
        val edge = (32 * resources.displayMetrics.density).toInt()
        val top = (zoom.height - band) / 2
        zoom.systemGestureExclusionRects = if (!on) emptyList() else listOf(
            android.graphics.Rect(0, top, edge, top + band),
            android.graphics.Rect(zoom.width - edge, top, zoom.width, top + band),
        )
    }

    private val hideRadar = Runnable { if (!radarTouching) radar.visibility = View.GONE }

    private fun scheduleRadarHide() {
        main.removeCallbacks(hideRadar)
        if (radar.visibility == View.VISIBLE && !radarTouching) main.postDelayed(hideRadar, 1500)
    }

    /** Radar tampil saat foto di-zoom > 1.2×; hilang 1,5 dtk setelah gestur berhenti dan saat zoom kembali ≤ 1.2×. */
    private fun updateRadar(s: Float) {
        if (!::radar.isInitialized) return
        val bmp = radar.bitmap
        if (asset.kind != AssetKind.PHOTO || comparing || bmp == null || s <= 1.2f) {
            main.removeCallbacks(hideRadar)
            radar.visibility = View.GONE
            return
        }
        radar.setViewport(zoom.visibleRectNorm(), zoom.width, zoom.height)
        radar.visibility = View.VISIBLE
        scheduleRadarHide()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        // sentuhan apa pun saat chrome terlihat: bangunkan penuh dan ulang hitung mundur
        if (ev.actionMasked == MotionEvent.ACTION_DOWN && ::chrome.isInitialized && chrome.visible) chrome.poke()
        return super.dispatchTouchEvent(ev)
    }

    private fun scrim(color: Int, alpha: Int, radius: Float = 0f) = GradientDrawable().apply {
        setColor((alpha shl 24) or (color and 0x00FFFFFF))
        cornerRadius = radius
    }

    private fun accentColor(c: com.vails.contract.ThemeColors): Int =
        ModuleAccentPrefs.get(this, "viewer") ?: renderer?.accent(c) ?: GlassStyle.accentFor(asset.kind, c)

    private fun applyTheme(t: ThemeApplier) {
        val c = t.colors
        val accent = accentColor(c)
        root.setBackgroundColor(c.background)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        microPill.background = android.graphics.drawable.InsetDrawable(GlassStyle.pill(t), 0, dp(4), 0, dp(4))
        // Kaca melayang: warna tema semi-transparan dengan garis aksen tipis.
        bottomPanel.background = android.graphics.drawable.GradientDrawable().apply {
            setColor((c.background and 0x00FFFFFF) or 0xCC000000.toInt())
            cornerRadius = dp(28).toFloat()
            setStroke(dp(1), (c.accent and 0x00FFFFFF) or 0x55000000)
        }
        titleView.background = GlassStyle.card(t)
        stateBox.background = GlassStyle.card(t)
        grabber.background = scrim(c.muted, 0xFF, dp(2).toFloat())
        hintView.background = scrim(0x000000, 0xB0, dp(14).toFloat())
        hintView.setTextColor(Color.WHITE)
        stateText.setTextColor(c.onBackground)
        stateText.typeface = t.typeface(ThemeApplier.Slot.BODY)
        titleView.setTextColor(c.onBackground)
        titleView.typeface = t.typeface(ThemeApplier.Slot.DISPLAY)
        pillMark.setColorFilter(c.onBackground)
        counterView.setTextColor(c.muted)
        typeBadge.setTextColor(accent)
        typeBadge.typeface = t.typeface(ThemeApplier.Slot.MONO)
        notesChip.setTextColor(c.onBackground)
        notesChip.typeface = t.typeface(ThemeApplier.Slot.MONO)
        renderNotesChip()
        redactChip.setTextColor(
            ColorStateList(arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf()), intArrayOf(c.ok, c.onBackground)),
        )
        timeCur.setTextColor(c.muted); timeTotal.setTextColor(c.muted)
        timeCur.typeface = t.typeface(ThemeApplier.Slot.MONO); timeTotal.typeface = t.typeface(ThemeApplier.Slot.MONO)
        markerText.setTextColor(c.accent)
        markerText.typeface = t.typeface(ThemeApplier.Slot.BODY)
        seekBar.progressTintList = ColorStateList.valueOf(accent)
        seekBar.thumbTintList = ColorStateList.valueOf(accent)
        waveform.colorBar = c.muted
        waveform.colorPlayed = accent
        waveform.colorMarker = c.warn
        waveform.colorHook = c.accent
        waveform.colorBand = (0x4D shl 24) or (accent and 0x00FFFFFF)
        waveform.colorBubbleBg = (0xF2 shl 24) or (c.surface and 0x00FFFFFF)
        waveform.colorBubbleText = c.onBackground
        waveform.bubbleTypeface = t.typeface(ThemeApplier.Slot.MONO)
        renderer?.onThemeChanged(t, accent)
        transcriptSheet.applyTheme(t, accent)
        seekBar.colorMarker = c.warn
        seekBar.colorBand = (0x4D shl 24) or (accent and 0x00FFFFFF)
        notesSheet.applyTheme(t)
        inspectorSheet.applyTheme(t)
        radar.background = GlassStyle.card(t)
        radar.frameColor = accent
        waveform.invalidate()
        for (ch in chips) {
            ch.background = t.chip()
            ch.setTextColor(t.chipTextColors())
            ch.typeface = t.typeface(ThemeApplier.Slot.BODY)
        }
        fitChip.background = GlassStyle.pill(t)
        fitChip.setTextColor(c.onBackground)
        fitChip.typeface = t.typeface(ThemeApplier.Slot.MONO)
        playBtn.background = t.buttonPrimary()
        playBtn.setTextColor(c.onPrimary)
        restyleDock()
        if (::backdrop.isInitialized) backdrop.request()
        mediaHolder.setBackgroundColor(if (asset.kind == AssetKind.AUDIO) c.background else Color.BLACK)
    }

    private fun renderNotesChip() {
        notesChip.text = Icons.withPrefix(notesChip, R.drawable.ic_editor, noteCount.toString(), notesChip.currentTextColor)
        notesChip.contentDescription = "Catatan: $noteCount"
    }

    /** Kompatibel dengan pemanggil lama: true = tampil penuh, false = sembunyikan. */
    private fun setControls(visible: Boolean) {
        if (visible) chrome.poke() else chrome.hide()
    }

    private val hideTitle = Runnable { titleView.visibility = View.GONE }

    private fun showPlaylist() {
        if (playlist.size <= 1) { toast("Hanya satu aset di pustaka"); return }
        val redact = GestureZonePrefs.redact(this)
        val items = playlist.mapIndexed { i, a -> "${i + 1}. " + (if (redact) "(disamarkan)" else a.title) }.toTypedArray()
        VailsDialog.Builder(this)
            .setTitle("Playlist")
            .setItems(items) { _, which -> index = which; loadAsset(playlist[which], 0) }
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun shutterFlash() {
        flashView.animate().cancel()
        flashView.visibility = View.VISIBLE
        flashView.alpha = 0.85f
        flashView.animate().alpha(0f).setDuration(120).withEndAction { flashView.visibility = View.GONE }.start()
        flashView.performHapticFeedback(
            if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY,
        )
    }

    // ---- overlay status ----
    private fun showState(msg: String, error: Boolean) {
        stateIsError = error
        stateText.text = msg
        stateActions.visibility = if (error) View.VISIBLE else View.GONE
        stateBox.visibility = View.VISIBLE
        main.removeCallbacks(loadTimeout)
        if (!error) main.postDelayed(loadTimeout, 15_000)
        chrome.poke()   // memuat/error: chrome selalu tampil
        notifyState()
    }

    private fun hideState() {
        main.removeCallbacks(loadTimeout)
        stateBox.visibility = View.GONE
        chrome.poke()
        notifyState()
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
                    .setTitle(com.vails.core.ui.Redaction.name(this, name))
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
        applySecure()
        if (::asset.isInitialized) refreshMarkers()
        renderer?.onRedactChanged()
        notifyState()
        if (on) titleView.visibility = View.GONE
        refreshFilmstrip()
        flash(if (on) "Redaksi aktif" else "Redaksi mati")
    }

    /** Opsional (Menu [V]): saat Redaksi aktif, layar recents/tangkapan layar dihitamkan (FLAG_SECURE). */
    private fun applySecure() {
        val on = GestureZonePrefs.redact(this) && getSharedPreferences(PREFS_GLASS, MODE_PRIVATE).getBoolean(KEY_SECURE, false)
        if (on) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
    }

    private fun updateRedactChip() {
        val on = GestureZonePrefs.redact(this)
        redactChip.setIconRes(if (on) R.drawable.ic_visibility_off else R.drawable.ic_visibility)
        redactChip.isSelected = on
    }

    private fun updateTypeBadge() {
        typeBadge.text = if (comparing) "COMPARE A/B" else asset.kind.name + if (playlist.size > 1) " · ${index + 1}/${playlist.size}" else ""
    }

    private fun refreshNoteBadge() {
        if (!::asset.isInitialized || !::notesChip.isInitialized) return
        val a = asset
        val gen = generation
        try {
            worker.execute {
                val n = Library.notes.countForAsset(a.id)
                runOnUiThread { if (!isDestroyed && gen == generation) { noteCount = n; renderNotesChip() } }
            }
        } catch (e: java.util.concurrent.RejectedExecutionException) {
            // activity sedang ditutup
        }
    }

    override fun onResume() {
        super.onResume()
        if (::redactChip.isInitialized) updateRedactChip()
        applySecure()
        refreshNoteBadge()   // setelah kembali dari Laci Catatan
        if (::notesSheet.isInitialized && notesSheet.isOpen) refreshSheet()
    }

    private fun flash(text: String) {
        hintView.text = text
        hintView.visibility = View.VISIBLE
        main.removeCallbacks(hideHint)
        main.postDelayed(hideHint, 700)
    }

    private val hideHint = Runnable { hintView.visibility = View.GONE }

    private fun toast(msg: String) = com.vails.core.ui.VailsToast.show(this, msg)

    // ------------------------------------------------------------------------------------ renderer stage

    /** Jembatan sempit untuk [StageRenderer]; renderer tidak mengenal ViewerHost. */
    private val stageCtx = object : StageContext {
        override val activity: Activity get() = this@ViewerHost
        override val mediaHolder: FrameLayout get() = this@ViewerHost.mediaHolder
        override val player: PlayerController get() = this@ViewerHost.player
        override val startMs: Int get() = pendingStartMs
        override val redacted: Boolean get() = GestureZonePrefs.redact(this@ViewerHost)
        override val generation: Int get() = this@ViewerHost.generation
        override fun isAlive(gen: Int): Boolean = !isDestroyed && gen == this@ViewerHost.generation
        override fun theme(): ThemeApplier = ThemeManager.current
        override fun runBackground(block: () -> Unit) {
            try { worker.execute(block) } catch (e: java.util.concurrent.RejectedExecutionException) { /* activity sedang ditutup */ }
        }
        override fun runOnUi(block: () -> Unit) { runOnUiThread(block) }
        override fun showState(message: String, error: Boolean) = this@ViewerHost.showState(message, error)
        override fun hideState() = this@ViewerHost.hideState()
        override fun info(): StageInfo = this@ViewerHost.stageInfo()
        override fun noteMarkersMs(): List<Long> = noteMarkerTimes
        override fun perform(action: StageAction) = performStageAction(action)
        override fun openPinned(p: PinnedNote) = this@ViewerHost.openPinned(p)
        override fun startPlayback() {
            applyClip(pendingStartMs)
            updateAbLabel()
            player.play()
        }
        override fun onWaveformPeaks(peaks: FloatArray?) { waveform.peaks = peaks; backdrop.request() }
        override fun amplitudeAt(positionMs: Long): Float = waveform.amplitudeAt(positionMs)
        override fun onPhotoReady(radarSample: Bitmap) { radar.bitmap = radarSample; backdrop.request() }
        override fun setKeepScreenOn(on: Boolean) { root.keepScreenOn = on }
    }

    private fun stageInfo(): StageInfo {
        val ab = player.pointA >= 0 && player.pointB > player.pointA
        val cv = compareView
        return StageInfo(
            positionMs = player.positionMs.toLong(),
            speedLabel = fmtSpeed(player.speed),
            loopLabel = player.loopMode.label,
            abLabel = if (player.pointA >= 0 && player.pointB <= player.pointA) "A…" else "A-B",
            abActive = ab,
            zoomed = lastZoomed,
            comparing = comparing,
            compareModeLabel = if (cv != null && cv.mode != CompareView.Mode.SPLIT) "Mode: Ketuk A↔B" else "Mode: Geser",
            hasTranscript = transcriptRows.isNotEmpty(),
            pinned = pinnedNotes.map { PinnedNote(it.noteId, it.title, it.timestampMs) },
        )
    }

    private fun performStageAction(action: StageAction) {
        when (action) {
            StageAction.SPEED -> cycleSpeed()
            StageAction.FRAME_BACK -> frameStep(-1)
            StageAction.FRAME_FWD -> frameStep(1)
            StageAction.LOOP -> cycleLoop()
            StageAction.AB -> { toast(player.markAB()); updateAbLabel() }
            StageAction.CAPTURE -> captureAt(player.positionMs.toLong())
            StageAction.CAPTURE_NOTE -> { captureAt(player.positionMs.toLong()); addQuickNote() }
            StageAction.BOOKMARK -> addBookmark()
            StageAction.FIT -> { zoom.animateReset(); flash("Fit") }
            StageAction.COMPARE -> showCompareChooser()
            StageAction.MINI -> when {
                isTaskRoot -> toast("Mini PiP butuh layar Vails lain di belakang Viewer")
                MiniPip.start(this, Uri.parse(asset.uri), player.positionMs) -> { player.pause(); finish() }
                else -> toast("Video tidak bisa dibuka di Mini PiP")
            }
            StageAction.LOUPE -> { zoom.loupe = !zoom.loupe; flash(if (zoom.loupe) "Loupe aktif" else "Loupe mati") }
            StageAction.SNAPSHOT -> captureAt(0L)
            StageAction.NOTE -> addQuickNote()
            StageAction.NOTES -> notesSheet.toggle()
            StageAction.TRANSCRIPT -> if (transcriptRows.isEmpty()) importTranscript() else transcriptSheet.toggle()
            StageAction.COMPARE_MODE -> toggleCompareMode()
            StageAction.COMPARE_SWAP -> swapCompare()
            StageAction.COMPARE_CLOSE -> closeCompare()
        }
    }

    /** Hitung keadaan utama (§6) dan beri tahu renderer hanya bila berubah. */
    private fun notifyState() {
        val r = renderer ?: return
        if (!::stateBox.isInitialized) return
        val shown = stateBox.visibility == View.VISIBLE
        val st = StageState.resolve(
            loading = shown && !stateIsError,
            error = shown && stateIsError,
            comparing = comparing,
            zoomed = lastZoomed,
            playing = playingNow,
            redacted = GestureZonePrefs.redact(this),
        )
        if (st == lastState) return
        lastState = st
        r.onStateChanged(st)
        if (::backdrop.isInitialized) backdrop.request()
    }

    private fun photoBmp(): Bitmap? = (renderer as? PhotoStage)?.bitmap

    /** Blur latar: hanya API ≥ 31 dan bila tidak dimatikan pengguna (Menu [V]); bawaan ON. */
    private fun blurEnabled(): Boolean =
        Build.VERSION.SDK_INT >= 31 && getSharedPreferences(PREFS_GLASS, MODE_PRIVATE).getBoolean(KEY_BLUR, true)

    /** Catatan yang di-pin untuk aset ini → chip "edit cepat" di dock. */
    private fun refreshPins() {
        val a = asset
        val gen = generation
        try {
            worker.execute {
                val ids = Library.notes.pinned().map { it.noteId }.toSet()
                val mine = Library.notes.forAsset(a.id).filter { it.noteId in ids }.sortedBy { it.timestampMs ?: Long.MAX_VALUE }
                runOnUiThread {
                    if (isDestroyed || gen != generation) return@runOnUiThread
                    pinnedNotes = mine
                    applyDockMode()
                }
            }
        } catch (e: java.util.concurrent.RejectedExecutionException) {
            // activity sedang ditutup
        }
    }

    private fun openPinned(p: PinnedNote) {
        val n = pinnedNotes.firstOrNull { it.noteId == p.id } ?: return
        val ts = p.timestampMs
        if (ts != null && asset.kind != AssetKind.PHOTO) player.seekTo(ts.toInt())
        showEditNote(n)
    }

    // ------------------------------------------------------------------------------------ memuat aset

    private fun loadAsset(a: MediaAsset, startMs: Int) {
        saveResume()
        generation++
        val gen = generation
        closeCompare()
        radar.bitmap = null
        renderer?.detach()
        renderer = null
        player.release()
        player.clearAB()
        player.changeLoopMode(if (a.kind == AssetKind.VIDEO) PlayerController.LoopMode.ONE else PlayerController.LoopMode.OFF)
        mediaHolder.removeAllViews()
        zoom.resetZoom()
        markers = emptyList()
        transcriptRows = emptyList()
        transcriptSheet.setRows(emptyList())
        waveform.hooksMs = emptyList()
        waveform.abRange = null
        seekBar.markersMs = emptyList()
        lastMarkerIdx = -2
        playingNow = false
        noteMarkerTimes = emptyList()
        pinnedNotes = emptyList()
        lastZoomed = false
        lastState = null
        asset = a
        loadSubtitles()
        pendingStartMs = if (startMs == 0 && a.kind != AssetKind.PHOTO) resumePrefs().getInt(a.id, 0) else startMs
        // Handoff/share lewat router butuh resolver yang mengenal aset sementara (belum ada di indeks).
        router.assetResolver = AssetResolver { id -> if (id == asset.id) asset else Library.index.resolve(id) }

        titleView.visibility = View.GONE
        counterView.text = if (playlist.size > 1) "${index + 1}/${playlist.size}" else ""
        updateTypeBadge()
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

        val r: StageRenderer = when (a.kind) {
            AssetKind.VIDEO -> VideoStage(stageCtx)
            AssetKind.AUDIO -> AudioStage(stageCtx)
            AssetKind.PHOTO -> PhotoStage(stageCtx)
        }
        renderer = r
        dockExpanded = getSharedPreferences(PREFS_GLASS, MODE_PRIVATE).getBoolean(KEY_DOCK + a.kind.name, false)
        filmstripHasItems = false
        zoom.maxScale = r.maxZoom
        zoom.zoomEnabled = r.maxZoom > 1f
        updateAbLabel()
        handleZoomChanged(1f)
        ThemeManager.current.let { applyTheme(it) }
        applyDockMode()
        r.attach(mediaHolder, a)
        notifyState()
        refreshMarkers()
        refreshFilmstrip()
        refreshNoteBadge()
        if (notesSheet.isOpen) refreshSheet()
    }

    /** Klip non-destruktif dari MediaAsset: jadikan batas loop A-B dan mulai dari titik masuk. */
    private fun applyClip(startMs: Int) {
        val cin = asset.clipInMs
        val cout = asset.clipOutMs
        if (cin == null && cout == null) return
        player.setClip(cin, cout)
        if (cin != null && startMs == 0) player.seekTo(cin.toInt())
    }

    // ------------------------------------------------------------------------------------ PlayerController.Listener

    override fun onPrepared(durationMs: Int, videoWidth: Int, videoHeight: Int) {
        videoW = videoWidth
        videoH = videoHeight
        refreshPipParams()
        hideState()
        seekBar.max = max(durationMs, 1)
        timeTotal.text = TimeFormat.clock(durationMs.toLong())
        waveform.durationMs = durationMs.toLong()
        renderer?.onPrepared(durationMs, videoWidth, videoHeight)
    }

    override fun onProgress(positionMs: Int) {
        if (asset.kind != AssetKind.PHOTO) {
            val label = "+ Note @ " + TimeFormat.clock(positionMs.toLong())
            (dockViews["note"] as? TextView)?.let { if (it.text.toString() != label) it.text = label }
        }
        if (!seeking) {
            seekBar.progress = positionMs
            timeCur.text = TimeFormat.clock(positionMs.toLong())
        }
        waveform.positionMs = positionMs.toLong()
        renderer?.onProgress(positionMs.toLong())
        showCue(positionMs.toLong())
        if (transcriptRows.isNotEmpty()) transcriptSheet.setPosition(positionMs.toLong())
        if (notesSheet.isOpen) notesSheet.setPosition(positionMs.toLong())
        if (markers.isNotEmpty()) {
            val i = TranscriptMarkers.currentIndex(markers, positionMs.toLong())
            if (i != lastMarkerIdx) {
                lastMarkerIdx = i
                markerText.text = if (i >= 0) markers[i].text else ""
            }
        }
    }

    override fun onPlayingChanged(playing: Boolean) {
        refreshPipParams()
        if (Build.VERSION.SDK_INT >= 26) pipControls?.refresh()
        playBtn.setIconRes(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        playingNow = playing
        if (playing && asset.kind == AssetKind.AUDIO && bgAudioEnabled()) {
            BackgroundBridge.controller = bgController
            AudioPlaybackService.start(this)
        }
        BackgroundBridge.notifyState()
        renderer?.onPlayingChanged(playing)
        chrome.poke()   // memutar: hitung mundur hide (video); jeda: tampil tetap
        notifyState()
    }

    override fun onSeekComplete(positionMs: Int) {
        if (::backdrop.isInitialized) backdrop.request()
        if (captureAfterSeek) {
            captureAfterSeek = false
            main.postDelayed({ captureNow(positionMs.toLong()); burstAdvance() }, 250)
        }
    }

    override fun onCompleted() {
        playBtn.setIconRes(R.drawable.ic_play)
        renderer?.onPlayingChanged(false)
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
        flash(fmtSpeed(next))
        applyDockMode()
    }

    private fun cycleLoop() {
        val canAb = player.pointA >= 0 && player.pointB > player.pointA
        val next = when (player.loopMode) {
            PlayerController.LoopMode.OFF -> PlayerController.LoopMode.ONE
            PlayerController.LoopMode.ONE -> if (canAb) PlayerController.LoopMode.AB else PlayerController.LoopMode.OFF
            PlayerController.LoopMode.AB -> PlayerController.LoopMode.OFF
        }
        player.changeLoopMode(next)
        flash(next.label)
        applyDockMode()
    }

    private fun updateAbLabel() {
        val range = if (player.pointA >= 0 && player.pointB > player.pointA) player.pointA.toLong() to player.pointB.toLong() else null
        seekBar.abRange = range
        waveform.abRange = range
        applyDockMode()   // label dan status chip A-B / Loop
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
            ZoneAction.ZOOM_RESET -> { zoom.animateReset(); flash("Fit") }
            ZoneAction.OPEN_NOTES -> notesSheet.open()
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
        AssetKind.VIDEO -> renderer?.captureFrame(MAX_CAPTURE_EDGE)
        AssetKind.PHOTO -> if (comparing) compareView?.snapshot() else zoom.snapshot()
        AssetKind.AUDIO -> null
    }

    private fun captureNow(positionMs: Long) {
        val bmp = currentFrameBitmap()
        if (bmp == null) { toast("Tidak ada gambar untuk ditangkap"); return }
        shutterFlash()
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

    // ---- 1.2.2 part 9: burst capture + trek audio

    private var burstLeft = 0
    private var burstNextMs = 0L

    /** Tangkap [BURST_COUNT] frame berurutan tiap [BURST_STEP_MS] mulai dari posisi sekarang (video dijeda). */
    private fun startBurst() {
        if (asset.kind != AssetKind.VIDEO) { toast("Burst hanya untuk video"); return }
        if (burstLeft > 0) { toast("Burst masih berjalan"); return }
        player.pause()
        burstLeft = BURST_COUNT
        burstNextMs = player.positionMs.toLong()
        captureNow(burstNextMs)
        burstAdvance()
    }

    private fun burstAdvance() {
        if (burstLeft <= 0) return
        burstLeft--
        if (burstLeft == 0) { flash("Burst selesai"); return }
        burstNextMs += BURST_STEP_MS
        if (isDestroyed || burstNextMs >= player.durationMs) { burstLeft = 0; flash("Burst berhenti di akhir video"); return }
        captureAfterSeek = true
        player.seekTo(burstNextMs.toInt())
    }

    private fun showAudioTracks() {
        val tracks = player.audioTracks()
        if (tracks.size < 2) { toast(if (tracks.isEmpty()) "Trek audio tidak terbaca" else "Hanya ada satu trek audio"); return }
        VailsDialog.Builder(this)
            .setTitle("Trek audio")
            .setSingleChoiceItems(tracks.map { it.label }.toTypedArray(), tracks.indexOfFirst { it.selected }.coerceAtLeast(0)) { d, which ->
                toast(if (player.selectAudioTrack(tracks[which].index)) "Dipakai: ${tracks[which].label}" else "Perangkat menolak pindah trek")
                d.dismiss()
            }
            .show()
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
        if (a.kind == AssetKind.PHOTO) { filmstripHasItems = false; applyDockMode(); return }
        worker.execute {
            val list = Library.bookmarks.forAsset(a.id)
            val thumbs = list.map { b -> b.thumbPath?.let { p -> if (File(p).exists()) BitmapFactory.decodeFile(p) else null } }
            runOnUiThread {
                if (isDestroyed || gen != generation) return@runOnUiThread
                currentBookmarks = list
                filmstrip.removeAllViews()
                filmstripHasItems = list.isNotEmpty()
                applyDockMode()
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
                        if (GestureZonePrefs.redact(this@ViewerHost)) {
                            if (Build.VERSION.SDK_INT >= 31) setRenderEffect(RenderEffect.createBlurEffect(24f, 24f, Shader.TileMode.CLAMP))
                            else alpha = 0.15f
                        }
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
        VailsDialog.Builder(this)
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
        if (asset.kind == AssetKind.PHOTO) { showPhotoCompareChooser(); return }
        val withImage = currentBookmarks.filter { it.capturePath != null }
        if (asset.kind == AssetKind.AUDIO) { toast("Bandingkan hanya untuk video/foto"); return }
        if (withImage.isEmpty()) { toast("Ambil minimal satu capture dulu"); return }
        val a = currentFrameBitmap()
        if (a == null) { toast("Frame saat ini belum siap"); return }
        val labels = withImage.map { TimeFormat.clock(it.positionMs) + "  ·  " + it.label }.toTypedArray()
        VailsDialog.Builder(this)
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

    /** Curtain A/B foto: pilih foto B dari pustaka, tirai tampil langsung di stage. */
    private fun showPhotoCompareChooser() {
        if (photoBmp() == null) { toast("Foto belum siap"); return }
        val others = Library.index.all().map { it.asset }.filter { it.kind == AssetKind.PHOTO && it.id != asset.id }
        if (others.isEmpty()) { toast("Tidak ada foto lain di pustaka untuk dibandingkan"); return }
        val redact = GestureZonePrefs.redact(this)
        val labels = others.map { if (redact) "(disamarkan)" else it.title }.toTypedArray()
        VailsDialog.Builder(this)
            .setTitle("Pilih foto B")
            .setItems(labels) { _, which ->
                val pick = others[which]
                val gen = generation
                worker.execute {
                    val bmp = PhotoStage.decode(this, Uri.parse(pick.uri))
                    runOnUiThread {
                        if (isDestroyed || gen != generation) return@runOnUiThread
                        if (bmp == null) toast("Foto B tidak bisa dibaca") else startCompare(bmp)
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun startCompare(b: Bitmap) {
        val a = photoBmp() ?: return
        closeCompare()
        val cv = CompareView(this).apply { this.a = a; this.b = b }
        compareView = cv
        comparing = true
        root.addView(cv, root.indexOfChild(zoom) + 1, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        updateTypeBadge()
        applyDockMode()
        updateRadar(1f)
        chrome.poke()
        notifyState()
    }

    private fun closeCompare() {
        val cv = compareView ?: return
        root.removeView(cv)
        compareView = null
        comparing = false
        if (::bottomPanel.isInitialized) { updateTypeBadge(); applyDockMode(); notifyState() }
    }

    private fun toggleCompareMode() {
        val cv = compareView ?: return
        cv.mode = if (cv.mode == CompareView.Mode.SPLIT) CompareView.Mode.TOGGLE else CompareView.Mode.SPLIT
        applyDockMode()
    }

    private fun swapCompare() {
        val cv = compareView ?: return
        val t = cv.a
        cv.a = cv.b
        cv.b = t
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
        refreshPins()
        val hidden = GestureZonePrefs.redact(this)
        fun safe(s: String) = com.vails.core.ui.Redaction.mask(this, s).toString()
        fun title(s: String, empty: String) = if (hidden) empty else s.ifBlank { empty }
        if (a.kind == AssetKind.PHOTO) { markerText.visibility = View.GONE; return }
        worker.execute {
            val notes = Library.notes.forAsset(a.id)
            val list = ArrayList<Marker>()
            notes.filter { n -> n.tags.any { it.equals("transcript", true) || it.equals("lyrics", true) } }
                .forEach { list += TranscriptMarkers.parse(it.bodyMd).map { m -> Marker(m.timeMs, safe(m.text)) } }
            notes.filter { it.timestampMs != null && it.tags.none { t -> t.equals("transcript", true) || t.equals("lyrics", true) } }
                .forEach { list += Marker(it.timestampMs!!, title(it.title, "Catatan")) }
            val sorted = list.sortedBy { it.timeMs }
            val noteTimes = notes.filter { it.timestampMs != null && it.tags.none { t -> t.equals("transcript", true) || t.equals("lyrics", true) } }.map { it.timestampMs!! }
            // lembar transkrip audio (§4.3): baris lirik/transkrip + hook (catatan bertag "hook" ber-timestamp)
            val lineRows = ArrayList<TranscriptRow>()
            notes.filter { n -> n.tags.any { it.equals("transcript", true) || it.equals("lyrics", true) } }
                .forEach { n -> TranscriptMarkers.parse(n.bodyMd).filter { it.text.isNotBlank() }.forEach { lineRows += TranscriptRow(it.timeMs, safe(it.text)) } }
            val hookNotes = notes.filter { n ->
                n.timestampMs != null && n.tags.any { it.equals("hook", true) || it.equals("chapter", true) } &&
                    n.tags.none { t -> t.equals("transcript", true) || t.equals("lyrics", true) }
            }
            val hookTimes = hookNotes.map { it.timestampMs!! }
            val rows = (lineRows + hookNotes.map { TranscriptRow(it.timestampMs!!, title(it.title, "Hook"), true) }).sortedBy { it.timeMs }
            runOnUiThread {
                if (isDestroyed || gen != generation) return@runOnUiThread
                markers = sorted
                lastMarkerIdx = -2
                val isAudio = a.kind == AssetKind.AUDIO
                transcriptRows = if (isAudio) rows else emptyList()
                transcriptSheet.setRows(transcriptRows)
                waveform.markersMs = if (isAudio) noteTimes.filter { it !in hookTimes } else sorted.map { it.timeMs }
                waveform.hooksMs = if (isAudio) hookTimes else emptyList()
                noteMarkerTimes = noteTimes
                seekBar.markersMs = renderer?.scrubberMarkers() ?: noteTimes
                // audio dengan lembar teks: baris aktif tampil di lembar, bukan di atas waveform
                markerText.visibility = if (sorted.isEmpty() || transcriptRows.isNotEmpty()) View.GONE else View.VISIBLE
                if (sorted.isNotEmpty()) markerText.text = "Penanda: ${sorted.size} (ketuk untuk daftar)"
            }
        }
    }

    private fun editLyrics() {
        com.vails.core.ui.Redaction.guard(this) { openLyricsEditor() }
    }

    private fun openLyricsEditor() {
        val note = Library.notes.forAsset(asset.id).firstOrNull { n ->
            n.tags.any { it.equals("transcript", true) || it.equals("lyrics", true) }
        } ?: return toast("Belum ada catatan lirik untuk diedit")
        com.vails.core.ui.VailsInputSheet(this, "Edit lirik")
            .field("Satu baris per penanda waktu", note.bodyMd, 12)
            .show { (value) ->
                if (TranscriptMarkers.parse(value).isEmpty()) {
                    "Tidak ada penanda waktu yang terbaca"
                } else {
                    Library.notes.put(note.copy(bodyMd = value, updatedAt = System.currentTimeMillis()))
                    refreshMarkers()
                    null
                }
            }
    }

    private fun showMarkerList() {
        if (markers.isEmpty()) return
        val items = markers.map { TimeFormat.clock(it.timeMs) + "   " + it.text }.toTypedArray()
        VailsDialog.Builder(this)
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
        // opsi "Jeda saat menulis" (default aktif): video/audio dijeda selama editor terbuka
        val wasPlaying = pos != null && playingNow && getSharedPreferences(PREFS_GLASS, MODE_PRIVATE).getBoolean(KEY_PAUSE_WRITE, true)
        if (wasPlaying) player.pause()
        VailsDialog.Builder(this)
            .setTitle(if (pos != null) "Catatan @ " + TimeFormat.clock(pos) else "Catatan")
            .setView(input)
            .setOnDismissListener { if (wasPlaying) player.play() }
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
                    runOnUiThread { if (!isDestroyed) { flash("Catatan tersimpan"); refreshMarkers(); refreshNoteBadge(); refreshSheet() } }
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
        VailsDialog.Builder(this)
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

    private val sheetHost = object : NotesSheet.Host {
        override fun seekTo(ms: Long) = player.seekTo(ms.toInt())
        override fun redact() = GestureZonePrefs.redact(this@ViewerHost)
        override fun isTimed() = asset.kind != AssetKind.PHOTO
        override fun addNote() = addQuickNote()
        override fun createFromTemplate(t: NoteTemplate) {
            val pos = if (asset.kind != AssetKind.PHOTO) player.positionMs.toLong() else null
            val a = asset
            val note = NoteTemplates.create(t, "n-" + UUID.randomUUID().toString().take(8), System.currentTimeMillis(), assetId = a.id, timestampMs = pos)
            worker.execute {
                Library.notes.put(note)
                Library.refreshNoteCount(a.id)
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    refreshMarkers(); refreshNoteBadge(); refreshSheet()
                    editNote(note)   // fokus ke editor setelah memilih template
                }
            }
        }
        override fun editNote(n: MediaNote) = showEditNote(n)
        override fun togglePin(noteId: String) {
            worker.execute {
                Library.notes.setPinned(noteId, !Library.notes.isPinned(noteId))
                runOnUiThread { if (!isDestroyed) { refreshSheet(); refreshPins() } }
            }
        }
        override fun openBacklink(n: MediaNote) {
            val id = n.targetAssetId
            val url = n.targetSourceUrl
            if (id != null) Ui.report(this@ViewerHost, router.openAsset(id, n.timestampMs))
            else if (url != null) Ui.report(this@ViewerHost, router.openNotesForSource(url))
        }
        override fun openDrawer() { Ui.report(this@ViewerHost, router.openNotesFor(asset.id)) }
        override fun onSheetChanged(open: Boolean) {
            chrome.poke()
            if (open) {
                if (inspectorSheet.isOpen) inspectorSheet.close()   // satu sheet pada satu waktu
                notesSheet.setPosition(player.positionMs.toLong()); refreshSheet()
            }
        }
    }

    private fun refreshSheet() {
        if (!::notesSheet.isInitialized) return
        val a = asset
        val gen = generation
        try {
            worker.execute {
                val mine = Library.notes.forAsset(a.id).sortedWith(compareBy<MediaNote>({ it.timestampMs ?: Long.MAX_VALUE }, { -it.updatedAt }))
                val all = Library.notes.all()
                val urlOf = { x: MediaNote -> x.targetSourceUrl ?: x.targetAssetId?.let { Library.index.resolve(it)?.sourceUrl } }
                val creatorOf = { x: MediaNote -> x.targetAssetId?.let { Library.index.record(it)?.creator } }
                val links = LinkedHashMap<String, MediaNote>()
                for (src in mine) for (b in NoteGraph.related(src, all, urlOf, creatorOf, 10)) {
                    if (b.note.targetAssetId != a.id) links.putIfAbsent(b.note.noteId, b.note)
                }
                val pins = Library.notes.pinned().map { it.noteId }.toSet()
                runOnUiThread {
                    if (!isDestroyed && gen == generation) notesSheet.setData(mine, links.values.take(10), pins)
                }
            }
        } catch (e: java.util.concurrent.RejectedExecutionException) {
            // activity sedang ditutup
        }
    }

    private fun showEditNote(n: MediaNote) {
        com.vails.core.ui.Redaction.guard(this) { openNoteEditor(n) }
    }

    private fun openNoteEditor(n: MediaNote) {
        val input = EditText(this).apply {
            setText(if (n.bodyMd.isBlank()) n.title else n.title + "\n" + n.bodyMd)
            minLines = 5
            gravity = Gravity.TOP
        }
        VailsDialog.Builder(this)
            .setTitle(if (n.timestampMs != null) "Catatan @ " + TimeFormat.clock(n.timestampMs!!) else "Catatan")
            .setView(input)
            .setNegativeButton("Batal", null)
            .setNeutralButton("Hapus") { _, _ ->
                worker.execute {
                    Library.notes.delete(n.noteId)
                    n.targetAssetId?.let { Library.refreshNoteCount(it) }
                    runOnUiThread { if (!isDestroyed) { refreshMarkers(); refreshNoteBadge(); refreshSheet() } }
                }
            }
            .setPositiveButton("Simpan") { _, _ ->
                val text = input.text.toString().trim()
                if (text.isEmpty()) return@setPositiveButton
                val updated = n.copy(
                    title = text.lineSequence().first().take(80),
                    bodyMd = text.lineSequence().drop(1).joinToString("\n").trim(),
                    updatedAt = System.currentTimeMillis(),
                )
                worker.execute {
                    Library.notes.put(updated)
                    runOnUiThread { if (!isDestroyed) { refreshMarkers(); refreshSheet() } }
                }
            }
            .show()
    }

    // ------------------------------------------------------------------ alat tambahan

    private fun resumePrefs() = getSharedPreferences("viewer_resume", MODE_PRIVATE)

    /** Simpan posisi; awal dan 5 detik terakhir dianggap "mulai dari nol". */
    private fun saveResume() {
        if (!::asset.isInitialized || asset.kind == AssetKind.PHOTO) return
        val pos = player.positionMs
        if (player.durationMs <= 0 || pos <= 0) return
        val editor = resumePrefs().edit()
        if (pos < 5000 || pos > player.durationMs - 5000) editor.remove(asset.id) else editor.putInt(asset.id, pos)
        editor.apply()
    }

    /** Perkiraan 30 fps; presisi seek penuh mulai Android 8. */
    private fun frameStep(dir: Int) {
        player.pause()
        player.seekBy(dir * 33L)
        flash(if (dir < 0) "−1f" else "+1f")
    }

    private val sleepRunnable = Runnable {
        player.pause()
        toast("Timer tidur selesai")
    }

    private fun showSleepTimer() {
        val minutes = intArrayOf(0, 15, 30, 60)
        val labels = minutes.map { if (it == 0) "Matikan timer" else "$it menit" }.toTypedArray()
        VailsDialog.Builder(this)
            .setTitle("Timer tidur")
            .setItems(labels) { _, which ->
                main.removeCallbacks(sleepRunnable)
                if (minutes[which] > 0) {
                    main.postDelayed(sleepRunnable, minutes[which] * 60_000L)
                    toast("Jeda otomatis dalam ${minutes[which]} menit")
                }
            }
            .show()
    }

    private fun inPip() = Build.VERSION.SDK_INT >= 24 && isInPictureInPictureMode

    private fun enterPip() {
        if (Build.VERSION.SDK_INT < 26 || !packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            toast("Perangkat ini tidak mendukung PiP")
            return
        }
        zoom.resetZoom()
        val ok = try {
            enterPictureInPictureMode(pipParams())
        } catch (e: Exception) {
            false
        }
        if (!ok) toast("PiP ditolak sistem. Periksa izin PiP aplikasi")
    }

    private var videoW = 0
    private var videoH = 0

    private fun canAutoPip() = ::asset.isInitialized && asset.kind == AssetKind.VIDEO && player.isPlaying && !comparing

    @android.annotation.TargetApi(26)
    private fun pipParams(): android.app.PictureInPictureParams {
        val b = android.app.PictureInPictureParams.Builder()
        if (videoW > 0 && videoH > 0) {
            // Android hanya menerima rasio 1:2.39 sampai 2.39:1.
            val r = (videoW.toFloat() / videoH).coerceIn(0.42f, 2.38f)
            b.setAspectRatio(android.util.Rational((r * 1000).toInt(), 1000))
        }
        if (Build.VERSION.SDK_INT >= 31) b.setAutoEnterEnabled(canAutoPip())
        return b.build()
    }

    private fun refreshPipParams() {
        if (Build.VERSION.SDK_INT < 26 ||
            !packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) return
        try { setPictureInPictureParams(pipParams()) } catch (e: Exception) { }
    }

    /** Android 8-11 belum punya auto-enter: masuk PiP saat tombol Home ditekan. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT in 26..30 && canAutoPip()) enterPip()
    }

    /** Membuka layar lain dari Viewer (pemilih berkas, bagikan) tidak boleh memicu PiP. */
    override fun startActivityForResult(intent: android.content.Intent, requestCode: Int, options: Bundle?) {
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NO_USER_ACTION)
        super.startActivityForResult(intent, requestCode, options)
    }

    private var pipControls: PipControls? = null
    private val hiddenForPip = HashMap<View, Int>()

    /** Di jendela PiP hanya media yang tampil: tanpa judul, catatan, atau teks apa pun. */
    override fun onPictureInPictureModeChanged(isInPip: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPip, newConfig)
        if (Build.VERSION.SDK_INT >= 26) {
            pipControls?.stop()
            pipControls = null
            if (isInPip && asset.kind == AssetKind.VIDEO) {
                pipControls = PipControls(this, { player.isPlaying }) { if (player.isPlaying) player.pause() else player.play() }
                    .also { it.start() }
            }
        }
        if (isInPip) {
            zoom.resetZoom()
            val outer = root.parent as? ViewGroup
            val siblings = if (outer == null) emptyList() else (0 until outer.childCount).map { outer.getChildAt(it) }
            for (child in siblings + (0 until root.childCount).map { root.getChildAt(it) }) {
                if (child !== zoom && child !== root) {
                    hiddenForPip[child] = child.visibility
                    child.visibility = View.GONE
                }
            }
        } else {
            hiddenForPip.forEach { (child, visibility) -> child.visibility = visibility }
            hiddenForPip.clear()
        }
    }

    // ------------------------------------------------------------------ subtitle

    private var cues: List<Subtitles.Cue> = emptyList()
    private var subtitleOffsetMs = 0

    private fun showSubtitleSync() {
        val sheet = VailsSheet(this, "Sinkronkan subtitle")
        val value = sheet.text("")
        fun refresh() { value.text = "Geseran: $subtitleOffsetMs ms (positif = tampil lebih lambat)" }
        fun shift(ms: Int) {
            subtitleOffsetMs = if (ms == 0) 0 else subtitleOffsetMs + ms
            getSharedPreferences("vails_subsync", MODE_PRIVATE).edit().putInt(asset.id, subtitleOffsetMs).apply()
            refresh()
        }
        refresh()
        sheet.button("Lebih cepat 250 ms", close = false) { shift(-250) }
        sheet.button("Lebih lambat 250 ms", close = false) { shift(250) }
        sheet.button("Atur ulang", close = false) { shift(0) }
        sheet.show()
    }
    private var subtitleTarget: String? = null

    private val subtitleView: TextView by lazy {
        TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 16f
            gravity = Gravity.CENTER
            setShadowLayer(6f, 0f, 0f, Color.BLACK)
            setPadding(dp(16), dp(4), dp(16), dp(4))
            visibility = View.GONE
            root.addView(this, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply { bottomMargin = dp(160) })
        }
    }

    private fun subtitleFile(id: String) = java.io.File(filesDir, "subtitles/" + id.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".txt")

    private fun loadSubtitles() {
        val file = subtitleFile(asset.id)
        subtitleOffsetMs = getSharedPreferences("vails_subsync", MODE_PRIVATE).getInt(asset.id, 0)
        cues = if (asset.kind == AssetKind.VIDEO && file.exists()) Subtitles.parse(file.readText()) else emptyList()
        subtitleView.visibility = View.GONE
    }

    private fun showCue(positionMs: Long) {
        if (cues.isEmpty() || inPip()) return
        val text = Subtitles.textAt(cues, positionMs - subtitleOffsetMs)
        if (subtitleView.text.toString() != text) subtitleView.text = text
        subtitleView.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun pickSubtitle() {
        subtitleTarget = asset.id
        val pick = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(android.content.Intent.CATEGORY_OPENABLE)
            .setType("*/*")
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(pick, REQUEST_SUBTITLE)
        } catch (e: Exception) {
            toast("Tidak ada pemilih berkas")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_SUBTITLE || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        val id = subtitleTarget ?: return
        try {
            val bytes = contentResolver.openInputStream(uri)?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (out.size() <= MAX_SUBTITLE_BYTES) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                }
                out.toByteArray()
            } ?: return toast("Berkas tidak bisa dibaca")
            val text = String(bytes, Charsets.UTF_8)
            if (bytes.size > MAX_SUBTITLE_BYTES || Subtitles.parse(text).isEmpty()) {
                toast("Bukan subtitle SRT/VTT yang sah (maks 2 MB)")
                return
            }
            subtitleFile(id).apply { parentFile?.mkdirs() }.writeText(text)
            if (asset.id == id) {
                loadSubtitles()
                showCue(player.positionMs.toLong())
            }
            toast("Subtitle dimuat")
        } catch (e: Exception) {
            toast("Gagal memuat subtitle")
        }
    }

    // ------------------------------------------------------------------ foto

    private fun editPhoto() {
        val bitmap = photoBmp() ?: return toast("Foto belum selesai dimuat")
        com.vails.core.ui.Redaction.guard(this) {
            PhotoEditDialog(this, bitmap, asset.title) { saved ->
                playlist = playlist + saved
                index = playlist.lastIndex
                loadAsset(saved, 0)
            }.show()
        }
    }

    private fun showExif() {
        val tags = listOf(
            "Dibuat" to "DateTime", "Kamera" to "Make", "Model" to "Model", "Lebar" to "ImageWidth",
            "Tinggi" to "ImageLength", "Bukaan" to "FNumber", "Eksposur" to "ExposureTime",
            "ISO" to "ISOSpeedRatings", "Fokus" to "FocalLength", "Lintang" to "GPSLatitude", "Bujur" to "GPSLongitude",
        )
        val redact = GestureZonePrefs.redact(this)
        val lines = try {
            contentResolver.openInputStream(android.net.Uri.parse(asset.uri))?.use { input ->
                val exif = android.media.ExifInterface(input)
                tags.mapNotNull { (label, tag) ->
                    val value = exif.getAttribute(tag) ?: return@mapNotNull null
                    "$label: " + if (redact && tag.startsWith("GPS")) "(disamarkan)" else value
                }
            }.orEmpty()
        } catch (e: Exception) {
            emptyList()
        }
        com.vails.core.ui.VailsSheet(this, "Info EXIF").apply {
            text(if (lines.isEmpty()) "Tidak ada data EXIF." else lines.joinToString("\n"))
        }.show()
    }

    private fun renameCurrent() {
        val id = asset.id
        if (Library.index.record(id) == null) {
            toast("Hanya aset pustaka yang bisa diganti namanya")
            return
        }
        com.vails.core.ui.Redaction.guard(this) {
            val name = com.vails.core.library.AssetFiles.currentName(this, asset.uri) ?: return@guard toast("Berkas tidak ditemukan")
            com.vails.core.ui.VailsInputSheet(this, "Ganti nama")
                .field("Nama baru", name.substringBeforeLast('.'))
                .show { (base) ->
                    val store = com.vails.core.downloader.DownloadEngine.get(this).store
                    com.vails.core.library.AssetFiles.rename(this, store, id, base).also { problem ->
                        val updated = if (problem == null) Library.index.resolve(id) else null
                        if (updated != null) {
                            playlist = playlist.map { if (it.id == id) updated else it }
                            loadAsset(updated, player.positionMs)
                        }
                    }
                }
        }
    }

    private fun trashCurrent() {
        val removed = asset
        if (Library.index.record(removed.id) == null) {
            toast("Hanya aset pustaka yang bisa dipindahkan")
            return
        }
        Library.trash.add(removed.id)
        if (playlist.size <= 1) {
            toast("Dipindahkan ke Sampah. Pulihkan lewat Downloader › Antrean & jadwal")
            finish()
            return
        }
        val at = index
        playlist = playlist.filterNot { it.id == removed.id }
        index = at.coerceAtMost(playlist.lastIndex)
        loadAsset(playlist[index], 0)
        com.vails.core.ui.VailsToast.undo(this, "Dipindahkan ke Sampah", commit = {}) {
            Library.trash.restore(removed.id)
            playlist = playlist.toMutableList().apply { add(at.coerceAtMost(size), removed) }
            index = at.coerceAtMost(playlist.lastIndex)
            loadAsset(removed, 0)
        }
    }

    private fun showInspector() {
        if (notesSheet.isOpen) notesSheet.close()
        val content = inspector.buildView(
            asset,
            GestureZonePrefs.redact(this),
            { GestureZonePrefs.setRedact(this, it); updateRedactChip(); applySecure(); renderer?.onRedactChanged(); notifyState(); refreshFilmstrip() },
            { target -> Ui.report(this, router.handoffToFeature(asset.id, target)) },
        )
        inspectorSheet.show(content) { inspector.dispose() }
    }

    /** Aksi utama; sisanya ada di "Menu lengkap". */
    private fun showMenu(anchor: View) {
        val key = asset.id.removePrefix("dl-")
        val favorites = getSharedPreferences("vails_favorites", MODE_PRIVATE)
        val saved = favorites.getBoolean(key, false)
        fun action(icon: Int, label: String, id: Int) = Action(icon, label) { runMenu(id) }
        ActionSheet.show(this, listOf(
            Action(if (saved) R.drawable.ic_line_heart_filled else R.drawable.ic_line_heart, if (saved) "Hapus favorit" else "Favorit") {
                favorites.edit().putBoolean(key, !saved).apply()
                toast(if (saved) "Dihapus dari favorit" else "Ditambahkan ke favorit")
            },
            action(R.drawable.ic_line_share, "Bagikan", 7),
            action(R.drawable.ic_line_open, "Buka dengan aplikasi lain", 10),
            action(R.drawable.ic_line_edit, "Kirim ke Editor", 6),
            action(R.drawable.ic_line_convert, "Kirim ke Converter", 5),
            Action(R.drawable.ic_line_album, "Sematkan di Album") {
                com.vails.core.album.AlbumRepository.setPinned(this, listOf(asset.id), true)
                toast("Disematkan di Album")
            },
            action(R.drawable.ic_line_info, "File Inspector", 1),
            action(R.drawable.ic_line_edit, "Ganti nama", 16),
            action(R.drawable.ic_line_trash, "Pindahkan ke Sampah", 17),
            Action(R.drawable.ic_line_menu, "Menu lengkap") { showFullMenu() },
        )) {}
    }

    private fun showFullMenu() {
        val groups = listOfNotNull(
            "Tampilan" to setOf(8, 18, 19, 12, 15),
            ("Pemutaran" to setOf(26, 27, 20, 21, 29)).takeIf { asset.kind != AssetKind.PHOTO },
            "Subtitle & Catatan" to setOf(22, 23, 31, 3, 9, 14, 4),
            "Gestur" to setOf(2, 30),
            "Berkas & Integrasi" to setOf(1, 10, 6, 5, 7, 16, 17, 24, 25),
            "Sistem" to setOf(13, 11),
        )
        VailsDialog.Builder(this)
            .setTitle("Menu")
            .setItems(groups.map { it.first }.toTypedArray()) { _, i -> showMenuGroup(groups[i].first, groups[i].second) }
            .show()
    }

    private fun showMenuGroup(title: String, ids: Set<Int>) {
        val entries = ArrayList<Pair<Int, String>>()
        entries.add(1 to "File Inspector")
        entries.add(2 to "Zona gestur…")
        entries.add(3 to "Impor lirik/transkrip")
        entries.add(4 to "Daftar penanda")
        entries.add(5 to "Kirim ke Converter")
        entries.add(6 to "Kirim ke Editor")
        entries.add(7 to "Bagikan berkas")
        entries.add(8 to "Reset zoom")
        entries.add(9 to "Laci catatan")
        entries.add(10 to "Buka di aplikasi lain")
        entries.add(12 to if (getSharedPreferences(PREFS_GLASS, MODE_PRIVATE).getBoolean(KEY_RADAR_END, false)) "Radar di sisi kiri" else "Radar di sisi kanan")
        entries.add(13 to if (getSharedPreferences(PREFS_GLASS, MODE_PRIVATE).getBoolean(KEY_SECURE, false)) "Layar recents hitam saat Redaksi: ON" else "Layar recents hitam saat Redaksi: OFF")
        entries.add(14 to if (getSharedPreferences(PREFS_GLASS, MODE_PRIVATE).getBoolean(KEY_PAUSE_WRITE, true)) "Jeda saat menulis catatan: ON" else "Jeda saat menulis catatan: OFF")
        if (Build.VERSION.SDK_INT >= 31) {
            entries.add(15 to if (blurEnabled()) "Blur latar kaca: ON" else "Blur latar kaca: OFF")
        }
        if (asset.kind == AssetKind.VIDEO) {
            entries.add(18 to "Putar 90°")
            entries.add(19 to "Cermin horizontal")
            if (Build.VERSION.SDK_INT >= 26) entries.add(20 to "Picture-in-Picture")
            entries.add(26 to if (player.muted) "Nyalakan suara" else "Bisukan")
            entries.add(27 to "Trek audio…")
            entries.add(28 to "Burst capture ($BURST_COUNT frame)")
        }
        if (asset.kind != AssetKind.PHOTO) entries.add(21 to "Timer tidur")
        if (asset.kind == AssetKind.AUDIO) entries.add(29 to if (bgAudioEnabled()) "Putar di latar: ON" else "Putar di latar: OFF")
        if (asset.kind == AssetKind.VIDEO) {
            entries.add(22 to "Muat subtitle SRT/VTT")
            if (cues.isNotEmpty()) entries.add(23 to "Hapus subtitle")
            if (cues.isNotEmpty()) entries.add(31 to "Sinkronkan subtitle")
        }
        if (asset.kind == AssetKind.PHOTO) {
            entries.add(24 to "Sensor & pipet warna")
            entries.add(25 to "Info EXIF")
        }
        entries.add(16 to "Ganti nama")
        entries.add(17 to "Pindahkan ke Sampah")
        entries.add(11 to "Kembali")
        entries.add(30 to "Geser dan tekan")
        entries.retainAll { it.first in ids }
        VailsDialog.Builder(this)
            .setTitle(title)
            .setItems(entries.map { it.second }.toTypedArray()) { _, which ->
            runMenu(entries[which].first)
            }
            .show()
    }

    private fun runMenu(id: Int) {
            when (id) {
                1 -> showInspector()
                16 -> renameCurrent()
                22 -> pickSubtitle()
                23 -> { subtitleFile(asset.id).delete(); loadSubtitles() }
                24 -> editPhoto()
                25 -> showExif()
                18 -> (renderer as? VideoStage)?.rotate()
                19 -> (renderer as? VideoStage)?.flip()
                20 -> enterPip()
                26 -> { player.setMuted(!player.muted); toast(if (player.muted) "Suara dimatikan" else "Suara dinyalakan") }
                27 -> showAudioTracks()
                28 -> startBurst()
                29 -> {
                    val on = !bgAudioEnabled()
                    getSharedPreferences(PREFS_GLASS, MODE_PRIVATE).edit().putBoolean(KEY_BG_AUDIO, on).apply()
                    if (!on) AudioPlaybackService.stop(this) else BackgroundBridge.notifyState()
                    toast(if (on) "Audio lanjut di latar dengan kontrol layar kunci" else "Audio dijeda saat aplikasi ditutup")
                }
                21 -> showSleepTimer()
                17 -> trashCurrent()
                2 -> showZoneSettings()
                30 -> SwipeGestures.showSettings(this)
                31 -> showSubtitleSync()
                3 -> importTranscript()
                4 -> if (markers.isEmpty()) toast("Belum ada penanda") else showMarkerList()
                5 -> {
                    // Loop A-B aktif → bawa titik klip agar Converter mencatat clipInMs/clipOutMs.
                    val a = player.pointA.toLong()
                    val b = player.pointB.toLong()
                    if (a >= 0 && b > a) Ui.report(this, router.convertAssets(listOf(asset.id), clipInMs = a, clipOutMs = b))
                    else Ui.report(this, router.handoffToFeature(asset.id, ModuleRouter.HandoffTarget.CONVERTER))
                }
                6 -> Ui.report(this, router.handoffToFeature(asset.id, ModuleRouter.HandoffTarget.EDITOR))
                7 -> Ui.report(this, router.handoffToFeature(asset.id, ModuleRouter.HandoffTarget.SHARE))
                8 -> zoom.animateReset()
                9 -> Ui.report(this, router.openNotesFor(asset.id))
                10 -> openExternal()
                11 -> finishAfterTransition()
                13 -> {
                    val sp = getSharedPreferences(PREFS_GLASS, MODE_PRIVATE)
                    val on = !sp.getBoolean(KEY_SECURE, false)
                    sp.edit().putBoolean(KEY_SECURE, on).apply()
                    applySecure()
                    toast(if (on) "Layar recents hitam saat Redaksi aktif" else "Layar recents tidak dihitamkan")
                }
                14 -> {
                    val sp = getSharedPreferences(PREFS_GLASS, MODE_PRIVATE)
                    val on = !sp.getBoolean(KEY_PAUSE_WRITE, true)
                    sp.edit().putBoolean(KEY_PAUSE_WRITE, on).apply()
                    toast(if (on) "Video/audio dijeda saat menulis catatan" else "Pemutaran lanjut saat menulis catatan")
                }
                15 -> {
                    val sp = getSharedPreferences(PREFS_GLASS, MODE_PRIVATE)
                    val on = !sp.getBoolean(KEY_BLUR, true)
                    sp.edit().putBoolean(KEY_BLUR, on).apply()
                    backdrop.request(0L)
                    toast(if (on) "Blur latar kaca aktif" else "Blur latar kaca mati")
                }
                12 -> {
                    val sp = getSharedPreferences(PREFS_GLASS, MODE_PRIVATE)
                    sp.edit().putBoolean(KEY_RADAR_END, !sp.getBoolean(KEY_RADAR_END, false)).apply()
                    applyInsets()
                }
            }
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
            val sp = com.vails.core.ui.VailsSpinner(this).apply {
                adapter = ArrayAdapter(this@ViewerHost, android.R.layout.simple_spinner_dropdown_item, actions.map { it.label })
                setSelection(actions.indexOf(GestureZonePrefs.get(this@ViewerHost, z)).coerceAtLeast(0))
            }
            spinners[z] = sp
            box.addView(sp)
        }
        box.addView(TextView(this).apply { text = "Lompatan seek"; setPadding(0, dp(10), 0, 0) })
        val choices = GestureZonePrefs.STEP_CHOICES
        val stepSpinner = com.vails.core.ui.VailsSpinner(this).apply {
            adapter = ArrayAdapter(this@ViewerHost, android.R.layout.simple_spinner_dropdown_item, choices.map { "${it / 1000} detik" })
            setSelection(choices.indexOf(GestureZonePrefs.seekStepMs(this@ViewerHost)).coerceAtLeast(0))
        }
        box.addView(stepSpinner)
        VailsDialog.Builder(this)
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
        private const val REQUEST_SUBTITLE = 41
        private const val MAX_SUBTITLE_BYTES = 2 * 1024 * 1024

        private const val PREFS_GLASS = "viewer_glass"
        private const val KEY_DOCK = "dock_expanded_"
        private const val KEY_PAUSE_WRITE = "pause_on_write"
        private const val KEY_RADAR_END = "radar_end"
        private const val KEY_SECURE = "secure_on_redact"
        private const val KEY_BLUR = "glass_blur"
        private const val KEY_BG_AUDIO = "bg_audio"
        private const val BACKDROP_FRAME_EDGE = 480f
        private const val MAX_PHOTO_EDGE = 2560
        private const val MAX_CAPTURE_EDGE = 1920f
        private const val BURST_COUNT = 5
        private const val BURST_STEP_MS = 200L

        @Volatile
        private var active: WeakReference<ViewerHost>? = null

        /**
         * Titik masuk untuk ModuleRouter.captureFrame (lewat ViewerEntry). Hanya bekerja bila aset itu sedang
         * terbuka di Viewer; selain itu Failure yang jelas.
         */
        fun requestCapture(assetId: String?, positionMs: Long): ModuleResult {
            val host = active?.get()?.takeIf { it::asset.isInitialized }
                ?: return ModuleResult.Failure("Viewer belum terbuka — buka aset dulu")
            if (assetId != null && host.asset.id != assetId) {
                return ModuleResult.Failure("Aset ini tidak sedang dibuka di Viewer")
            }
            host.runOnUiThread { host.captureAt(positionMs) }
            return ModuleResult.Success("Capture diminta")
        }
    }
}
