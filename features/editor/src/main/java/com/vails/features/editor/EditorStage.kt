package com.vails.features.editor

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import com.vails.features.editor.studio.*
import com.vails.contract.*
import java.io.File

/** Host tipis: status strip, preview, pemilih tier, dan tombol ekspor. Ganti tier tidak membuang proyek. */
class EditorStage(private val activity: Activity, private val container: ViewGroup) : FullScreenStage, EditorHost {
    override var onMenu: (() -> Unit)? = null
    override val context: Context get() = activity
    override val session = EditorSession(activity, ::say)
    override var simpleTab = 0
    override var slot = 1
    override var selectedKey: Long? = null
    override var keyParam = KeyParam.EXPOSURE
    override var selectedClip = 0
    override var layer = TimelineLayer.VIDEO
    override val filters = FilterStrip(activity) { edit(session.engine.state.copy(filter = it)) }

    private var requested = emptyList<String>()
    private var caps = EditorCapabilities.resolve()
    private var tier = EditorTier.SIMPLE
    private var shownVideo: Uri? = null
    private var playing = false
    private var segments = emptyList<PlaySegment>()
    private var segment = 0
    private var seeking = false
    /** Berkas yang sedang dimuat pemutar (bisa klip, bukan video utama). */
    private var loaded: Uri? = null
    private fun load(piece: PlaySegment) {
        val uri = Uri.parse(piece.source)
        if (uri != loaded) { video.setVideoURI(uri); loaded = uri }
    }

    /** Lanjut ke potongan berikutnya; di akhir potongan terakhir, berhenti. */
    private fun advance() {
        val now = segments.getOrNull(segment)
        val next = segments.getOrNull(segment + 1)
        if (!playing || now == null || next == null) return pause()
        segment++
        if (next.source != now.source || next.inMs != now.outMs) {
            seeking = true
            load(next)
            // VideoView menyimpan posisi & perintah putar sampai berkas siap.
            video.seekTo(next.inMs.toInt())
            video.start()
        }
        video.removeCallbacks(stopAtEnd)
        video.post(stopAtEnd)
    }
    /** Posisi ruler dari posisi pemutar, di dalam potongan yang sedang diputar. */
    private fun rulerAt(source: Long) = segments.getOrNull(segment)
        ?.let { (it.start + source - it.inMs).coerceIn(it.start, it.end) } ?: source
    private var root: View? = null
    private var closed = false

    private val status = TextView(activity).apply {
        tag = "vt:text.muted vt:font.mono"
        textSize = 12f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val image = ImageView(activity).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
    private val video = PlayerSurface(activity)
    private val handles = CanvasHandles(activity)
    /** Nilai slider yang sedang digeser saat video diputar. */
    private var liveDraft: EditState? = null
    private val live = LivePreview(activity, video, ::liveState, { session.profile.videoHeight }, ::showLive)
    private fun liveState(): Pair<EditState, Long>? {
        val s = liveDraft ?: session.engine.state
        if (!s.changesPicture()) { video.look(null); return null }
        // Bisa dikerjakan GPU: putar video asli + efek Media3. Selain itu pakai salinan frame.
        if (video.look(s)) return null
        video.look(null)
        return s to rulerAt(video.currentPosition.toLong())
    }
    private fun showLive(frame: android.graphics.Bitmap?) {
        if (!playing) return
        if (frame != null) {
            image.setImageBitmap(frame)
            image.setBackgroundColor(android.graphics.Color.BLACK)
        }
        image.visibility = if (frame == null) View.GONE else View.VISIBLE
    }
    private val hint = TextView(activity).apply {
        text = "Ketuk untuk membuka media"
        tag = "vt:text.muted"
        gravity = Gravity.CENTER
    }
    private val canvasBox = FrameLayout(activity)
    private val dock = EditorDock(activity, onTool = ::selectTool, onExport = { session.export() })
    private var studio = StudioState()
    private val inspector = StudioInspector(activity, { pick(Pick.MEDIA) }, { edit(EditState()) }) { studio = it; rebuild() }
    private val panel get() = if (tier == EditorTier.STUDIO) inspector.content else dock.panel
    private val body = LinearLayout(activity)
    private val stageColumn = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val topBar = EditorTopBar(activity, { onMenu?.invoke() }, ::switchTier, { session.export() },
        { session.engine.undo(); rebuild() }, { session.engine.redo(); rebuild() })
    private val previewBar = PreviewBar(activity, ::toggle, ::scrub, ::rebuild)
    private fun syncBar(timeMs: Long = session.timeMs) =
        previewBar.show(timeMs, if (session.isTimed) session.lengthMs else 0L, playing)
    private val stopAtEnd = object : Runnable {
        override fun run() {
            if (!playing) return
            if (video.isPlaying) {
                val at = video.currentPosition.toLong()
                val now = segments.getOrNull(segment) ?: return pause()
                // Setelah lompat, posisi lama bisa masih dilaporkan sesaat.
                if (seeking && at >= now.inMs - 500 && at < now.outMs) seeking = false
                if (!seeking && at >= now.outMs) return advance()
                if (!seeking) syncBar(rulerAt(at))
            }
            video.postDelayed(this, 100)
        }
    }
    private val projectFile get() = File(activity.filesDir, if (slot == 1) "editor/project.json" else "editor/project$slot.json")

    override fun create(intent: Intent?, state: Bundle?) {
        intent?.getStringExtra(EditorCapabilities.PARAM_TIERS)?.let { requested = it.split(",") }
        refreshCapabilities()
        studio = StudioState.decode(state?.getString("studio"))
        session.exportListener = ExportOverlay(activity, container)
        val ui = EditorUi(activity, dock.panel)
        val layout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(12), ui.dp(4), ui.dp(12), ui.dp(12))
        }
        layout.addView(topBar, LinearLayout.LayoutParams(-1, ui.dp(52)))
        status.setPadding(ui.dp(4), ui.dp(3), ui.dp(4), ui.dp(3))
        layout.addView(status)
        // Gambar di atas video: saat diam menampilkan frame berfilter.
        canvasBox.addView(video, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        canvasBox.addView(image, FrameLayout.LayoutParams(-1, -1))
        canvasBox.addView(handles, FrameLayout.LayoutParams(-1, -1))
        // Perbesaran pratinjau saja (dari tengah); tidak ikut diekspor.
        canvasBox.outlineProvider = android.view.ViewOutlineProvider.BOUNDS
        canvasBox.clipToOutline = true
        var previewZoom = 1
        val zoomButton = android.widget.TextView(activity).apply {
            text = "Zoom 1x"
            tag = "vt:pill"
            setPadding(ui.dp(10), ui.dp(6), ui.dp(10), ui.dp(6))
            setOnClickListener {
                previewZoom = previewZoom % 3 + 1
                text = "Zoom ${previewZoom}x"
                listOf<View>(video, image, handles).forEach { v -> v.scaleX = previewZoom.toFloat(); v.scaleY = previewZoom.toFloat() }
            }
        }
        setUpText()
        hint.setOnClickListener { pick(Pick.MEDIA) }
        canvasBox.addView(hint, FrameLayout.LayoutParams(-1, -1))
        canvasBox.addView(zoomButton, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END))
        // Kanvas mengambil semua sisa tinggi; dock dibatasi oleh fitDock().
        stageColumn.addView(canvasBox, LinearLayout.LayoutParams(-1, 0, 1f))
        stageColumn.addView(previewBar, LinearLayout.LayoutParams(-1, ui.dp(36)))
        layout.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        arrange()
        body.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (r - l != or - ol || b - t != ob - ot) body.post { arrange(); fitDock() }
        }
        canvasBox.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> canvasBox.post { fitDock() } }
        video.setOnCompletionListener { advance() }
        video.bake = { frame, look -> session.renderer.renderVideoFrame(frame, look, look.inMs, 0) }
        video.bakeAt = { frame, look, time -> session.renderer.renderVideoFrame(frame, look, time, 0) }
        session.gpuEffects = { state ->
            video.effectsFor(state, allowCpu = true).also {
                GpuExport.note = video.slowEffects.takeIf { names -> names.isNotEmpty() }
                    ?.let { names -> "Efek di CPU (lebih lambat): " + names.joinToString() }.orEmpty()
            }
        }
        ProjectCanvas.active?.let { spec ->
            val back = View(activity).apply { setBackgroundColor(spec.color) }
            canvasBox.addView(back, 0, FrameLayout.LayoutParams(0, 0, Gravity.CENTER))
            canvasBox.addOnLayoutChangeListener { box, _, _, _, _, _, _, _, _ ->
                val aspect = spec.width.toFloat() / spec.height
                val w = minOf(box.width, (box.height * aspect).toInt())
                val h = (w / aspect).toInt()
                if (back.layoutParams.width != w || back.layoutParams.height != h)
                    box.post { back.layoutParams = FrameLayout.LayoutParams(w, h, Gravity.CENTER) }
            }
        }
        container.addView(layout)
        root = layout
        state?.getString("tiers")?.takeIf { it.isNotEmpty() }?.let { requested = it.split(","); refreshCapabilities() }
        val warning = state?.getString("project")?.let { restore(it) }
        simpleTab = state?.getInt("tool") ?: 0
        layer = TimelineLayer.values().getOrElse(state?.getInt("layer") ?: 0) { TimelineLayer.VIDEO }
        rebuild()
        warning?.takeIf { it.isNotEmpty() }?.let(::say)
    }

    private fun refreshCapabilities() {
        caps = EditorCapabilities.resolve(requested, EditorPresets.tiers(VailsFiles.packsDir(activity)))
        tier = EditorCapabilities.fallback(tier, caps.tiers)
        if (!caps.has(EditorFeature.EXPORT_PROFILE) || session.profile !in availableProfiles()) session.profile = ExportProfiles.DEFAULT
    }

    private fun availableProfiles() = ExportProfiles.ALL + EditorPresets.loadExportProfiles(VailsFiles.packsDir(activity))

    private val sideBySide get() = body.width > body.height

    /** Portrait: panel di bawah kanvas. Landscape: panel di samping. */
    private fun arrange() {
        val side = sideBySide
        val orientation = if (side) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        if (stageColumn.parent != null && body.orientation == orientation) return
        body.removeAllViews()
        body.orientation = orientation
        body.addView(stageColumn, if (side) LinearLayout.LayoutParams(0, -1, 1f) else LinearLayout.LayoutParams(-1, 0, 1f))
        body.addView(dock, if (side) LinearLayout.LayoutParams(0, -1, .8f) else LinearLayout.LayoutParams(-1, -2))
        body.addView(inspector, if (side) LinearLayout.LayoutParams(0, -1, .8f) else LinearLayout.LayoutParams(-1, -2))
    }

    override fun rebuild() {
        dock.panel.removeAllViews()
        dock.pinned.removeAllViews()
        inspector.content.removeAllViews()
        val inStudio = tier == EditorTier.STUDIO
        dock.visibility = if (inStudio) View.GONE else View.VISIBLE
        inspector.visibility = if (inStudio) View.VISIBLE else View.GONE
        if (studio.section !in studio.sections(caps)) studio = studio.copy(section = studio.sections(caps).firstOrNull() ?: StudioSection.COLOR)
        arrange()
        val ui = EditorUi(activity, panel)
        when (tier) {
            EditorTier.SIMPLE -> SimplePanel.build(ui, this)
            EditorTier.TIMELINE -> TimelinePanel.build(ui, this, caps, dock.pinned)
            EditorTier.STUDIO -> { inspector.show(studio, caps); StudioPanel.build(ui, this, studio.section) }
        }
        previewBar.vector = inStudio
        topBar.select(tier, caps.tiers)
        // Di Simple, Ekspor ada di dock.
        topBar.export.visibility = if (tier == EditorTier.SIMPLE) View.GONE else View.VISIBLE
        val engine = session.engine
        dock.update(tier, simpleTab)
        topBar.mode(engine.canUndo, engine.canRedo)
        canvasBox.post { fitDock() }
        topBar.export.contentDescription = when (session.exportPlan) {
            ExportPlan.PHOTO -> "Ekspor foto · ${session.profile.label}"
            ExportPlan.RENDER_VIDEO -> "Ekspor video (render)"
            ExportPlan.MIX_AUDIO -> "Ekspor campuran (WAV)"
            ExportPlan.TRIM -> "Ekspor potongan"
        }
        applyTheme()
        redraw()
        say("Siap")
    }

    private fun fitDock() {
        if (tier == EditorTier.STUDIO) { inspector.fit(body.height, sideBySide); return }
        root?.let { dock.fit(canvasBox.height, tier != EditorTier.SIMPLE, it.height, sideBySide) }
    }

    /** Tab alat selalu kembali ke Simple; proyek dan riwayat tidak disentuh. */
    private fun selectTool(tool: Int) {
        simpleTab = tool
        tier = EditorTier.SIMPLE
        rebuild()
    }

    private fun switchTier(next: EditorTier) {
        if (next in caps.tiers) { tier = next; rebuild() }
        else {
            say("${next.label} dibuka oleh paket preset editor")
            ModuleRouter(activity).openPackageManager()
        }
    }

    private fun redraw(draft: EditState = session.engine.state) {
        val source = session.source
        video.visibility = if (session.isTimed) View.VISIBLE else View.GONE
        showText(draft)
        layerViews.show(if (session.source == null) emptyList() else draft.layers)
        if (session.isTimed && source != null && source != shownVideo) { playing = false; video.setVideoURI(source); loaded = source }
        if (!session.isTimed && shownVideo != null) video.stopPlayback()
        shownVideo = source.takeIf { session.isTimed }
        // Saat diputar, gambar dikelola LivePreview; frame diam yang lama tidak boleh menimpanya.
        if (playing && session.isTimed) {
            handles.visibility = View.GONE
            hint.visibility = View.GONE
            return syncBar(rulerAt(video.currentPosition.toLong()))
        }
        live.stop()
        // Gagal merender (LUT/overlay/memori) tidak menjatuhkan layar; proyek tetap utuh.
        val still = try {
            session.preview(draft)
        } catch (t: Throwable) {
            if (!Failures.recoverable(t)) throw t
            Failures.report("editor", "preview", t)
            status.post { say("preview gagal (memori/berkas); proyek tidak diubah") }
            null
        }
        image.setImageBitmap(still)
        image.setBackgroundColor(
            if (!session.isTimed) 0
            else if (tier == EditorTier.STUDIO) com.vails.core.theme.ThemeManager.current.colors.background
            else android.graphics.Color.BLACK,
        )
        image.visibility = if (session.isTimed && (playing || still == null)) View.GONE else View.VISIBLE
        handles.show(still?.width ?: 0, still?.height ?: 0)
        handles.visibility = image.visibility
        hint.visibility = if (source == null) View.VISIBLE else View.GONE
        filters.source(session.bitmap ?: session.frame)
        if (session.isTimed && still == null) showFrame(session.timeMs)
        syncBar()
    }

    private fun showFrame(ms: Long) = session.requestFrame(ms) { if (!closed && session.frame != null) redraw() }

    // Ditunda satu putaran agar view yang sedang disentuh tidak dilepas di tengah callback.
    // ---- Teks: tersedia di ketiga mode ----

    private val title = ImageView(activity).apply { scaleType = ImageView.ScaleType.FIT_XY; contentDescription = "Teks, geser untuk memindah" }
    private val textBar = android.widget.LinearLayout(activity)
    private var titleState = EditState()
    private val layerViews by lazy {
        LayerViews(canvasBox, title, ::frameRect, { if (session.isTimed) session.timeMs - session.engine.state.inMs else 0L }) { next ->
            LayerStack.selected = next.id
            val s = session.engine.state
            edit(s.copy(layers = s.layers.map { if (it.id == next.id) next else it })); redraw()
        }
    }
    private var titleBitmap: android.graphics.Bitmap? = null

    private fun setUpText() {
        fun dp(v: Int) = (v * activity.resources.displayMetrics.density).toInt()
        canvasBox.addView(title, FrameLayout.LayoutParams(0, 0))
        fun pill(label: String, run: () -> Unit) = TextView(activity).apply {
            text = label
            tag = "vt:pill"
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { run() }
            textBar.addView(this, android.widget.LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        }
        pill("Teks") {
            if (session.source == null) return@pill say("buka media dulu")
            com.vails.core.ui.VailsInputSheet(activity, "Teks").field("Isi teks (kosongkan untuk menghapus)", session.engine.state.text, 3)
                .show { values -> edit(session.engine.state.copy(text = values[0])); redraw(); null }
        }
        pill("Ukuran") {
            val sizes = listOf(.05f, .08f, .12f, .17f)
            val s = session.engine.state
            edit(s.copy(textSize = sizes[(sizes.indexOf(s.textSize) + 1) % sizes.size])); redraw()
        }
        pill("Warna") {
            val colors = listOf(-1, -256, -65536, -16711681, -16777216)
            val s = session.engine.state
            edit(s.copy(textColor = colors[(colors.indexOf(s.textColor) + 1) % colors.size])); redraw()
        }
        canvasBox.addView(textBar, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START))
        var dx = 0f
        var dy = 0f
        title.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    dx = v.x - e.rawX; dy = v.y - e.rawY
                    v.parent.requestDisallowInterceptTouchEvent(true)
                }
                android.view.MotionEvent.ACTION_MOVE -> { v.x = e.rawX + dx; v.y = e.rawY + dy }
                android.view.MotionEvent.ACTION_UP -> {
                    val frame = frameRect()
                    if (frame.width() > 0 && frame.height() > 0) {
                        val x = ((v.x + v.width / 2f - frame.left) / frame.width()).coerceIn(0f, 1f)
                        val y = ((v.y + v.height / 2f - frame.top) / frame.height()).coerceIn(0f, 1f)
                        edit(session.engine.state.copy(textX = x, textY = y)); redraw()
                    }
                }
            }
            true
        }
        // Ukuran bingkai berubah (video siap, layar diputar) berarti teks ditata ulang.
        video.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> title.post { layoutText() } }
        image.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> title.post { layoutText() } }
    }

    /** Daerah gambar (bukan seluruh kanvas) dalam koordinat canvasBox. */
    private fun frameRect(): android.graphics.RectF {
        val drawable = image.drawable
        if (session.isTimed) return android.graphics.RectF(video.left.toFloat(), video.top.toFloat(), video.right.toFloat(), video.bottom.toFloat())
        if (drawable == null || drawable.intrinsicWidth <= 0 || drawable.intrinsicHeight <= 0) return android.graphics.RectF()
        val k = minOf(image.width.toFloat() / drawable.intrinsicWidth, image.height.toFloat() / drawable.intrinsicHeight)
        val w = drawable.intrinsicWidth * k
        val h = drawable.intrinsicHeight * k
        val left = image.left + (image.width - w) / 2
        val top = image.top + (image.height - h) / 2
        return android.graphics.RectF(left, top, left + w, top + h)
    }

    private fun showText(state: EditState) {
        titleState = state
        titleBitmap = if (state.text.isEmpty() || session.source == null) null else TextLayer.bitmap(state)
        title.setImageBitmap(titleBitmap)
        title.post { layoutText() }
    }

    private fun layoutText() {
        val bitmap = titleBitmap
        val frame = frameRect()
        title.visibility = if (bitmap == null || frame.width() <= 0) View.GONE else View.VISIBLE
        if (bitmap == null || frame.width() <= 0) return
        val spot = TextLayer.place(bitmap, titleState, frame.width(), frame.height())
        val params = title.layoutParams
        params.width = spot.width().toInt()
        params.height = spot.height().toInt()
        title.layoutParams = params
        title.translationX = frame.left + spot.left
        title.translationY = frame.top + spot.top
    }

    override fun edit(next: EditState) {
        session.engine.apply(next)
        liveDraft = null
        panel.post { rebuild() }
    }

    override fun preview(draft: EditState) {
        if (playing) liveDraft = draft else redraw(draft)
    }

    override fun scrub(ms: Long) {
        session.timeMs = ms
        if (session.isTimed) {
            playing = false
            live.stop()
            video.pause()
            video.seekTo(ms.toInt())
            showFrame(ms)
            syncBar()
        } else redraw()
    }

    override fun play() = playFrom(session.engine.state.inMs)

    /** Tombol bar melanjutkan posisi; di luar rentang trim mulai dari awal rentang. */
    private fun toggle() {
        if (playing) return pause()
        val start = session.engine.state.inMs
        val last = session.engine.state.playSegments(session.source.toString(), session.endMs).last().end
        playFrom(if (session.timeMs >= start && session.timeMs < last - 100) session.timeMs else start)
    }

    private fun playFrom(ms: Long) {
        if (!session.isTimed) return
        video.removeCallbacks(stopAtEnd)
        segments = session.engine.state.playSegments(session.source.toString(), session.endMs)
        segment = segments.indexOfLast { ms >= it.start }.coerceAtLeast(0)
        seeking = false
        val piece = segments[segment]
        load(piece)
        video.seekTo((piece.inMs + ms - piece.start).toInt())
        playing = true
        image.visibility = View.GONE
        handles.visibility = View.GONE
        video.start()
        liveDraft = null
        live.start()
        syncBar(ms)
        video.post(stopAtEnd)
    }

    override fun pause() {
        video.pause()
        live.stop()
        liveDraft = null
        if (!playing) return
        playing = false
        session.timeMs = rulerAt(video.currentPosition.toLong())
        redraw()
        showFrame(session.timeMs)
    }

    override fun say(text: String) {
        val s = session.engine.state
        val keys = KeyParam.values().sumOf { s.keys(it).size }
        status.text = EditorStatus.line(text, session.durationMs, keys, activity.filesDir.usableSpace)
    }

    override fun pick(request: Int) {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
        when (request) {
            Pick.MEDIA -> i.setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*", "audio/*"))
            Pick.OVERLAY, Pick.LAYER -> i.setType("image/*")
            Pick.TRACK2 -> i.setType("audio/*")
            Pick.CLIP -> i.setType("video/*")
            else -> i.setType("*/*")
        }
        runCatching { activity.startActivityForResult(i, request) }.onFailure { say("pemilih berkas tidak tersedia") }
    }

    override fun result(requestCode: Int, resultCode: Int, data: Intent?) {
        val uri = data?.data ?: return
        if (requestCode !in Pick.MEDIA..Pick.LAYER || resultCode != Activity.RESULT_OK) return
        runCatching { activity.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val s = session.engine.state
        val text = uri.toString()
        when (requestCode) {
            Pick.LUT -> if (session.renderer.lut(text) != null) edit(s.copy(lut = text)) else say("LUT .cube tidak valid")
            Pick.OVERLAY -> if (session.renderer.overlay(text) != null) edit(s.copy(overlay = text)) else say("overlay tidak bisa dibuka")
            Pick.TRACK2 -> edit(s.copy(track2 = text))
            Pick.LAYER -> {
                val layer = Layer(System.currentTimeMillis(), false, text)
                if (s.layers.size >= LayerStack.MAX) say("maksimal ${LayerStack.MAX} layer")
                else if (LayerStack.bitmap(activity, layer) == null) say("gambar tidak bisa dibuka")
                else { LayerStack.selected = layer.id; edit(s.copy(layers = s.layers + layer)); redraw(); rebuild() }
            }
            Pick.CLIP -> session.addClip(uri).let { error -> if (error != null) say(error) else { selectedClip = s.clips.size; rebuild() } }
            else -> open(uri)
        }
    }

    private fun open(uri: Uri) {
        if (session.open(uri)) { selectedKey = null; rebuild() } else say("media tidak bisa dibuka")
    }

    /** @return "" bila sukses, selain itu peringatan. Proyek rusak tidak mengubah proyek aktif. */
    private fun restore(text: String): String {
        val project = runCatching { EditorProject.decode(text) }.getOrNull() ?: return "proyek tidak bisa dimuat"
        val loaded = session.engine.restore(project.state) {
            project.uri.isEmpty() || session.load(Uri.parse(project.uri))
        }
        if (!loaded) return "media sumber tidak terbaca; proyek aktif tidak diubah"
        tier = EditorCapabilities.fallback(project.tier, caps.tiers)
        selectedKey = null
        // Profil dari paket yang sudah dicopot, atau tanpa Studio, kembali ke standar.
        session.profile = availableProfiles().firstOrNull { it.id == project.profile && caps.has(EditorFeature.EXPORT_PROFILE) }
            ?: ExportProfiles.DEFAULT
        return ""
    }

    override fun saveProject() {
        runCatching { session.snapshot(tier).save(projectFile) }
            .onSuccess { say("proyek tersimpan") }.onFailure { say("gagal menyimpan proyek") }
    }

    override fun loadProject() {
        val warning = runCatching { restore(projectFile.readText()) }.getOrDefault("proyek tidak bisa dimuat")
        rebuild()
        if (warning.isNotEmpty()) say(warning)
    }

    override fun save(out: Bundle) {
        out.putString("project", session.snapshot(tier).encode())
        out.putString("tiers", requested.joinToString(","))
        out.putInt("tool", simpleTab)
        out.putInt("layer", layer.ordinal)
        out.putString("studio", studio.encode())
    }

    override fun start() {
        EditorInbox.tiers?.let { EditorInbox.tiers = null; requested = requested + it.split(",") }
        refreshCapabilities()
        EditorInbox.tier?.let { EditorInbox.tier = null; tier = EditorCapabilities.requested(it, tier, caps.tiers) }
        val incoming = EditorInbox.uri
        EditorInbox.uri = null
        if (incoming == null) rebuild() else { rebuild(); open(Uri.parse(incoming)) }
    }

    override fun stop() { pause() }
    override fun applyTheme() {
        root?.let { ModuleRouter.defaultViewStyler?.style(it) }
        inspector.tint()
        syncBar()
        val engine = session.engine
        topBar.mode(engine.canUndo, engine.canRedo)
    }
    override fun close() {
        if (closed) return
        closed = true
        playing = false
        video.removeCallbacks(stopAtEnd)
        live.stop()
        video.stopPlayback()
        image.setImageBitmap(null)
        container.removeAllViews()
    }
}

/** Apakah editan mengubah gambar; bila tidak, video asli diputar tanpa render ulang. */
internal fun EditState.changesPicture() = fx.any { it.on } || lut.isNotEmpty() || overlay.isNotEmpty() || vignette ||
    rotation != 0 || crop.contains(':') || exposureKeys.isNotEmpty() || contrastKeys.isNotEmpty() || saturationKeys.isNotEmpty() ||
    !matrix(inMs).contentEquals(EditState().matrix())
