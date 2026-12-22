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
class EditorStage(private val activity: Activity, private val container: ViewGroup) : EmbeddedStage, EditorHost {
    override val context: Context get() = activity
    override val session = EditorSession(activity, ::say)
    override var simpleTab = 0
    override var slot = 1
    override var selectedKey: Long? = null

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
    private val header = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val panel = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val exportButton = TextView(activity).apply {
        tag = "vt:btn.primary"
        gravity = Gravity.CENTER
        setOnClickListener { session.export() }
    }
    private val stopAtEnd = object : Runnable {
        override fun run() {
            if (!video.isPlaying) return
            if (video.currentPosition >= session.endMs) pause() else video.postDelayed(this, 100)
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
        layout.addView(status)
        layout.addView(header)
        layout.addView(FrameLayout(activity).apply {
            // Gambar di atas video: saat diam menampilkan frame berfilter.
            addView(video, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
            addView(image, FrameLayout.LayoutParams(-1, -1))
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        layout.addView(ScrollView(activity).apply { addView(panel) }, LinearLayout.LayoutParams(-1, 0, 1.2f))
        layout.addView(exportButton, LinearLayout.LayoutParams(-1, ui.dp(52)))
        video.setOnCompletionListener { pause() }
        container.addView(layout)
        root = layout
        state?.getString("tiers")?.takeIf { it.isNotEmpty() }?.let { requested = it.split(","); refreshCapabilities() }
        val warning = state?.getString("project")?.let { restore(it) }
        rebuild()
        warning?.takeIf { it.isNotEmpty() }?.let(::say)
    }

    private fun refreshCapabilities() {
        caps = EditorCapabilities.resolve(requested, EditorPresets.tiers(VailsFiles.packsDir(activity)))
        tier = EditorCapabilities.fallback(tier, caps.tiers)
        if (!caps.has(EditorFeature.EXPORT_PROFILE)) session.profile = ExportProfiles.DEFAULT
    }

    override fun rebuild() {
        header.removeAllViews()
        panel.removeAllViews()
        val engine = session.engine
        val top = EditorUi(activity, header)
        top.chips(EditorTier.values().map { t ->
            val open = t in caps.tiers
            Chip(if (open) t.label else "${t.label} · terkunci", t == tier) {
                if (open) { tier = t; rebuild() }
                else {
                    say("${t.label} dibuka oleh paket preset editor")
                    ModuleRouter(activity).openPackageManager()
                }
            }
        })
        top.chips(
            Chip("Buka media") { pick(Pick.MEDIA) },
            Chip("Undo") { engine.undo(); rebuild() },
            Chip("Redo") { engine.redo(); rebuild() },
        )
        val ui = EditorUi(activity, panel)
        when (tier) {
            EditorTier.SIMPLE -> SimplePanel.build(ui, this)
            EditorTier.TIMELINE -> TimelinePanel.build(ui, this)
            EditorTier.STUDIO -> StudioPanel.build(ui, this, caps)
        }
        exportButton.text = when {
            !session.isTimed -> "Ekspor foto · ${session.profile.label}"
            session.exportRenders -> "Ekspor video (render)"
            else -> "Ekspor potongan"
        }
        applyTheme()
        redraw()
        say(when {
            session.source == null -> "buka media untuk mulai"
            session.isTimed -> "video/audio ${TimeFormat.clock(session.durationMs)}"
            else -> "foto · ${engine.state.exposureKeys.size} keyframe"
        })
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
        if (session.isTimed && still == null) showFrame(session.timeMs)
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
        } else redraw()
    }

    override fun play() {
        video.removeCallbacks(stopAtEnd)
        video.seekTo(session.engine.state.inMs.toInt())
        playing = true
        image.visibility = View.GONE
        video.start()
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

    override fun say(text: String) { status.text = "${tier.label} · $text" }

    override fun pick(request: Int) {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
        when (request) {
            Pick.MEDIA -> i.setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*", "audio/*"))
            Pick.OVERLAY -> i.setType("image/*")
            Pick.TRACK2 -> i.setType("audio/*")
            else -> i.setType("*/*")
        }
        runCatching { activity.startActivityForResult(i, request) }.onFailure { say("pemilih berkas tidak tersedia") }
    }

    override fun result(requestCode: Int, resultCode: Int, data: Intent?) {
        val uri = data?.data ?: return
        if (requestCode !in Pick.MEDIA..Pick.TRACK2 || resultCode != Activity.RESULT_OK) return
        runCatching { activity.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val s = session.engine.state
        val text = uri.toString()
        when (requestCode) {
            Pick.LUT -> if (session.renderer.lut(text) != null) edit(s.copy(lut = text)) else say("LUT .cube tidak valid")
            Pick.OVERLAY -> if (session.renderer.overlay(text) != null) edit(s.copy(overlay = text)) else say("overlay tidak bisa dibuka")
            Pick.TRACK2 -> edit(s.copy(track2 = text))
            else -> open(uri)
        }
    }

    private fun open(uri: Uri) {
        if (session.open(uri)) { selectedKey = null; rebuild() } else say("media tidak bisa dibuka")
    }

    /** @return "" bila sukses, selain itu peringatan. Proyek rusak tidak mengubah proyek aktif. */
    private fun restore(text: String): String {
        val project = runCatching { EditorProject.decode(text) }.getOrNull() ?: return "proyek tidak bisa dimuat"
        session.engine.reset(project.state)
        tier = EditorCapabilities.fallback(project.tier, caps.tiers)
        selectedKey = null
        return if (project.uri.isNotEmpty() && !session.load(Uri.parse(project.uri))) "media sumber tidak terbaca" else ""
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
    }

    override fun start() {
        EditorInbox.tiers?.let { EditorInbox.tiers = null; requested = requested + it.split(",") }
        refreshCapabilities()
        val incoming = EditorInbox.uri
        EditorInbox.uri = null
        if (incoming == null) rebuild() else { rebuild(); open(Uri.parse(incoming)) }
    }

    override fun stop() { pause() }
    override fun applyTheme() { root?.let { ModuleRouter.defaultViewStyler?.style(it) } }
    override fun close() { video.stopPlayback(); container.removeAllViews() }
}
