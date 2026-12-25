package com.vails.core.viewer.stage

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.net.Uri
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.ViewGroup
import android.widget.FrameLayout
import com.vails.contract.AssetKind
import com.vails.contract.MediaAsset
import com.vails.contract.ThemeColors
import com.vails.core.R
import com.vails.core.viewer.glass.GlassStyle
import kotlin.math.max
import kotlin.math.min

/** Stage video: TextureView + MediaPlayer. Pinch 1×–6×, seek zona L/C/R, Capture Frame, filmstrip. */
class VideoStage(private val ctx: StageContext) : StageRenderer {

    override val kind = AssetKind.VIDEO
    override val maxZoom = 6f

    private var textureView: TextureView? = null
    private var videoW = 0
    private var videoH = 0
    private var turns = 0
    private var mirrored = false

    fun rotate() {
        turns = (turns + 1) % 4
        fit()
    }

    fun flip() {
        mirrored = !mirrored
        fit()
    }

    override fun attach(host: ViewGroup, asset: MediaAsset) {
        val uri = Uri.parse(asset.uri)
        val startMs = ctx.startMs
        val tv = TextureView(ctx.activity)
        textureView = tv
        host.addView(tv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER))
        var surface: Surface? = null
        tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                surface = Surface(st)
                ctx.player.load(uri, surface, startMs)
                ctx.startPlayback()
            }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = Unit
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                ctx.player.attachSurface(null)
                surface?.release()
                surface = null
                return true
            }
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
        }
    }

    override fun detach() {
        textureView = null
        videoW = 0
        videoH = 0
    }

    override fun accent(colors: ThemeColors): Int = GlassStyle.accentFor(kind, colors)

    override fun onPrepared(durationMs: Int, videoWidth: Int, videoHeight: Int) {
        videoW = videoWidth
        videoH = videoHeight
        fit()
    }

    override fun onLayoutChanged() = fit()

    private fun fit() {
        val tv = textureView ?: return
        if (videoW <= 0 || videoH <= 0) return
        val holder = ctx.mediaHolder
        val cw = holder.width
        val ch = holder.height
        if (cw == 0 || ch == 0) { holder.post { fit() }; return }
        val sideways = turns % 2 == 1
        val s = min(cw / (if (sideways) videoH else videoW).toFloat(), ch / (if (sideways) videoW else videoH).toFloat())
        tv.rotation = turns * 90f
        // Cermin mengikuti arah layar, juga saat video diputar menyamping.
        tv.scaleX = if (mirrored && !sideways) -1f else 1f
        tv.scaleY = if (mirrored && sideways) -1f else 1f
        tv.layoutParams = FrameLayout.LayoutParams((videoW * s).toInt(), (videoH * s).toInt(), Gravity.CENTER)
    }

    override fun captureFrame(maxEdge: Float): Bitmap? {
        val tv = textureView ?: return null
        return if (videoW > 0 && videoH > 0) {
            val s = min(1f, maxEdge / max(videoW, videoH).toFloat())
            tv.getBitmap(max(1, (videoW * s).toInt()), max(1, (videoH * s).toInt()))
        } else tv.bitmap
    }

    override fun buildDock(expanded: Boolean): DockSpec {
        val i = ctx.info()
        val chips = if (!expanded) emptyList() else buildList {
            add(DockChip("fback", label = "−1f", description = "Mundur satu frame") { ctx.perform(StageAction.FRAME_BACK) })
            add(DockChip("ffwd", label = "+1f", description = "Maju satu frame") { ctx.perform(StageAction.FRAME_FWD) })
            add(DockChip("speed", label = i.speedLabel, description = "Kecepatan putar") { ctx.perform(StageAction.SPEED) })
            add(DockChip("loop", label = i.loopLabel, description = "Mode ulang") { ctx.perform(StageAction.LOOP) })
            add(DockChip("ab", label = i.abLabel, selected = i.abActive, description = "Loop A-B") { ctx.perform(StageAction.AB) })
            add(
                DockChip(
                    "capture", iconRes = R.drawable.ic_capture, style = DockChip.Style.RING, description = "Capture frame",
                    onLongClick = { ctx.perform(StageAction.CAPTURE_NOTE) },
                ) { ctx.perform(StageAction.CAPTURE) },
            )
            add(DockChip("bookmark", label = "Bookmark") { ctx.perform(StageAction.BOOKMARK) })
            add(DockChip("mini", label = "Mini") { ctx.perform(StageAction.MINI) })
            add(DockChip("compare", label = "Bandingkan") { ctx.perform(StageAction.COMPARE) })
            add(DockChip("note", label = DockLabels.note(true, i.positionMs)) { ctx.perform(StageAction.NOTE) })
            add(DockChip("notes", label = "Catatan") { ctx.perform(StageAction.NOTES) })
            addAll(DockLabels.pins(i.pinned, ctx))
        }
        return DockSpec(expandable = true, chips = chips, showFilmstrip = expanded)
    }

    override fun scrubberMarkers(): List<Long> = ctx.noteMarkersMs()

    override fun onStateChanged(state: StageState) {
        // layar tetap menyala hanya saat video benar-benar diputar
        ctx.setKeepScreenOn(ctx.player.isPlaying && state != StageState.ERROR && state != StageState.LOADING)
    }

    override fun onPlayingChanged(playing: Boolean) = ctx.setKeepScreenOn(playing)
}
