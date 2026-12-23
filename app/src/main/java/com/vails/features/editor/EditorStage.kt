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
    override val filters = FilterStrip(activity) { edit(session.engine.state.copy(filter = it)) }

    private var requested = emptyList<String>()
    private var caps = EditorCapabilities.resolve()
    private var tier = EditorTier.SIMPLE
    private var shownVideo: Uri? = null
    private var playing = false
    private var root: View? = null

    private val status = TextView(activity).apply {
        tag = "vt:text.muted vt:font.mono"
        textSize = 12f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val image = ImageView(activity).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
    private val video = VideoView(activity)
    private val handles = CanvasHandles(activity)
    private val hint = TextView(activity).apply {
        text = "Buka Media untuk mulai"
        tag = "vt:text.muted"
        gravity = Gravity.CENTER
    }
    private val canvasBox = FrameLayout(activity)
    private val dock = EditorDock(
        activity,
        onOpen = { pick(Pick.MEDIA) },
        onUndo = { session.engine.undo(); rebuild() },
        onRedo = { session.engine.redo(); rebuild() },
        // Reset = satu langkah edit biasa, jadi bisa di-Undo tanpa dialog konfirmasi.
        onReset = { edit(EditState()) },
        onTool = ::selectTool,
        onTier = ::switchTier,
    )
    private val panel get() = dock.panel
    private val topBar = EditorTopBar(activity, { onMenu?.invoke() }, ::switchTier, { session.export() })
    private val previewBar = PreviewBar(activity, ::toggle, ::scrub, ::rebuild)
    private fun syncBar(timeMs: Long = session.timeMs) =
        previewBar.show(timeMs, if (session.isTimed) session.lengthMs else 0L, playing)
    private val stopAtEnd = object : Runnable {
        override fun run() {
            if (!playing) return
            if (video.isPlaying) {
                val at = video.currentPosition.toLong()
                if (at >= session.endMs) return pause()
                syncBar(at)
            }
            video.postDelayed(this, 100)
        }
    }
    private val projectFile get() = File(activity.filesDir, if (slot == 1) "editor/project.json" else "editor/project$slot.json")

    override fun create(intent: Intent?, state: Bundle?) {
        intent?.getStringExtra(EditorCapabilities.PARAM_TIERS)?.let { requested = it.split(",") }
        refreshCapabilities()
        val ui = EditorUi(activity, panel)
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
        canvasBox.addView(hint, FrameLayout.LayoutParams(-1, -1))
        // Kanvas mengambil semua sisa tinggi; dock dibatasi oleh fitDock().
        layout.addView(canvasBox, LinearLayout.LayoutParams(-1, 0, 1f))
        layout.addView(previewBar, LinearLayout.LayoutParams(-1, ui.dp(36)))
        layout.addView(dock, LinearLayout.LayoutParams(-1, -2))
        canvasBox.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> canvasBox.post { fitDock() } }
        video.setOnCompletionListener { pause() }
        container.addView(layout)
        root = layout
        state?.getString("tiers")?.takeIf { it.isNotEmpty() }?.let { requested = it.split(","); refreshCapabilities() }
        val warning = state?.getString("project")?.let { restore(it) }
        simpleTab = state?.getInt("tool") ?: 0
        rebuild()
        warning?.takeIf { it.isNotEmpty() }?.let(::say)
    }

    private fun refreshCapabilities() {
        caps = EditorCapabilities.resolve(requested, EditorPresets.tiers(VailsFiles.packsDir(activity)))
        tier = EditorCapabilities.fallback(tier, caps.tiers)
        if (!caps.has(EditorFeature.EXPORT_PROFILE) || session.profile !in availableProfiles()) session.profile = ExportProfiles.DEFAULT
    }

    private fun availableProfiles() = ExportProfiles.ALL + EditorPresets.loadExportProfiles(VailsFiles.packsDir(activity))

    override fun rebuild() {
        panel.removeAllViews()
        val ui = EditorUi(activity, panel)
        when (tier) {
            EditorTier.SIMPLE -> SimplePanel.build(ui, this)
            EditorTier.TIMELINE -> TimelinePanel.build(ui, this, caps)
            EditorTier.STUDIO -> StudioPanel.build(ui, this, caps)
        }
        topBar.select(tier, caps.tiers)
        val engine = session.engine
        dock.update(tier, caps.tiers, simpleTab, engine.canUndo, engine.canRedo, engine.state != EditState())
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
        root?.let { dock.fit(canvasBox.height, tier != EditorTier.SIMPLE, it.height) }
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
        if (session.isTimed && source != shownVideo) { playing = false; video.setVideoURI(source) }
        if (!session.isTimed && shownVideo != null) video.stopPlayback()
        shownVideo = source.takeIf { session.isTimed }
        val still = session.preview(draft)
        image.setImageBitmap(still)
        image.setBackgroundColor(if (session.isTimed) android.graphics.Color.BLACK else 0)
        image.visibility = if (session.isTimed && (playing || still == null)) View.GONE else View.VISIBLE
        handles.show(still?.width ?: 0, still?.height ?: 0)
        handles.visibility = image.visibility
        hint.visibility = if (source == null) View.VISIBLE else View.GONE
        filters.source(session.bitmap ?: session.frame)
        if (session.isTimed && still == null) showFrame(session.timeMs)
        syncBar()
    }

    private fun showFrame(ms: Long) = session.requestFrame(ms) { if (session.frame != null) redraw() }

    // Ditunda satu putaran agar view yang sedang disentuh tidak dilepas di tengah callback.
    override fun edit(next: EditState) {
        session.engine.apply(next)
        panel.post { rebuild() }
    }

    override fun preview(draft: EditState) = redraw(draft)

    override fun scrub(ms: Long) {
        session.timeMs = ms
        if (session.isTimed) {
            playing = false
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
        playFrom(if (session.timeMs >= start && session.timeMs < session.endMs - 100) session.timeMs else start)
    }

    private fun playFrom(ms: Long) {
        if (!session.isTimed) return
        video.removeCallbacks(stopAtEnd)
        video.seekTo(ms.toInt())
        playing = true
        image.visibility = View.GONE
        handles.visibility = View.GONE
        video.start()
        syncBar(ms)
        video.post(stopAtEnd)
    }

    override fun pause() {
        video.pause()
        if (!playing) return
        playing = false
        session.timeMs = video.currentPosition.toLong()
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
            Pick.OVERLAY -> i.setType("image/*")
            Pick.TRACK2 -> i.setType("audio/*")
            Pick.CLIP -> i.setType("video/*")
            else -> i.setType("*/*")
        }
        runCatching { activity.startActivityForResult(i, request) }.onFailure { say("pemilih berkas tidak tersedia") }
    }

    override fun result(requestCode: Int, resultCode: Int, data: Intent?) {
        val uri = data?.data ?: return
        if (requestCode !in Pick.MEDIA..Pick.CLIP || resultCode != Activity.RESULT_OK) return
        runCatching { activity.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val s = session.engine.state
        val text = uri.toString()
        when (requestCode) {
            Pick.LUT -> if (session.renderer.lut(text) != null) edit(s.copy(lut = text)) else say("LUT .cube tidak valid")
            Pick.OVERLAY -> if (session.renderer.overlay(text) != null) edit(s.copy(overlay = text)) else say("overlay tidak bisa dibuka")
            Pick.TRACK2 -> edit(s.copy(track2 = text))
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
    override fun applyTheme() { root?.let { ModuleRouter.defaultViewStyler?.style(it) } }
    override fun close() { video.stopPlayback(); container.removeAllViews() }
}
