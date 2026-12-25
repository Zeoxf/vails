package com.vails.core.viewer.stage

import android.graphics.Bitmap
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.vails.contract.AssetKind
import com.vails.contract.MediaAsset
import com.vails.contract.ThemeColors
import com.vails.core.theme.ThemeApplier
import com.vails.core.ui.Ui
import com.vails.core.viewer.MediaProbe
import com.vails.core.viewer.WaveformExtractor
import com.vails.core.viewer.glass.GlassStyle
import kotlin.math.min

/** Stage audio: sampul + ambient glow dari warna dominan sampul, label "Judul · Artis", waveform di dock. */
class AudioStage(private val ctx: StageContext) : StageRenderer {

    override val kind = AssetKind.AUDIO
    override val maxZoom = 1f

    private var asset: MediaAsset? = null
    private var glow: AmbientGlowView? = null
    private var label: TextView? = null
    private var artist: String? = null
    private var coverTint: Int? = null

    override fun attach(host: ViewGroup, asset: MediaAsset) {
        this.asset = asset
        val a = ctx.activity
        val uri = Uri.parse(asset.uri)
        val gen = ctx.generation
        val colors = ctx.theme().colors
        val accent = accent(colors)
        val panel = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }

        // sampul + ambient glow di belakangnya (§4.3); tanpa sampul, glow memakai aksen audio
        val side = min(Ui.dp(a, 340), (a.resources.displayMetrics.heightPixels * 0.42f).toInt())
        val coverSide = (side * 0.647f).toInt()
        val glowBox = FrameLayout(a)
        val g = AmbientGlowView(a).apply { glowColor = accent }
        glowBox.addView(g, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val cover = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; visibility = View.GONE }
        glowBox.addView(cover, FrameLayout.LayoutParams(coverSide, coverSide, Gravity.CENTER))
        panel.addView(glowBox, LinearLayout.LayoutParams(side, side))

        val l = TextView(a).apply {
            textSize = 18f
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(Ui.dp(a, 24), Ui.dp(a, 8), Ui.dp(a, 24), 0)
            setTextColor(colors.onBackground)
        }
        panel.addView(l)
        glow = g
        label = l
        artist = null
        coverTint = null
        renderLabel()
        host.addView(panel, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER))

        ctx.player.load(uri, null, ctx.startMs)
        ctx.startPlayback()

        ctx.runBackground {
            val art = MediaProbe.coverArt(a, uri)
            val artistName = MediaProbe.probe(a, asset).artist
            // warna dominan sampul: sampel 16x16, rata-rata berbobot saturasi
            val tint = art?.let { b ->
                try {
                    val s = Bitmap.createScaledBitmap(b, CoverColor.SAMPLE, CoverColor.SAMPLE, true)
                    val px = IntArray(s.width * s.height)
                    s.getPixels(px, 0, s.width, 0, 0, s.width, s.height)
                    CoverColor.dominant(px)
                } catch (e: Exception) { null }
            }
            val peaks = WaveformExtractor.extract(a, uri) { !ctx.isAlive(gen) }
            ctx.runOnUi {
                if (!ctx.isAlive(gen)) return@runOnUi
                if (art != null) { cover.setImageBitmap(art); cover.visibility = View.VISIBLE }
                coverTint = tint
                g.glowColor = tint ?: accent(ctx.theme().colors)
                artist = artistName
                renderLabel()
                ctx.onWaveformPeaks(peaks)
            }
        }
    }

    override fun detach() {
        glow = null
        label = null
        artist = null
        coverTint = null
        asset = null
    }

    override fun accent(colors: ThemeColors): Int = GlassStyle.accentFor(kind, colors)

    /** Label "Judul · Artis" di bawah sampul; disamarkan saat Redact. */
    private fun renderLabel() {
        val l = label ?: return
        val a = asset ?: return
        l.text = if (ctx.redacted) "••••••"
        else listOfNotNull(a.title, artist?.takeIf { it.isNotBlank() }).joinToString(" · ")
    }

    override fun onRedactChanged() = renderLabel()

    override fun onThemeChanged(theme: ThemeApplier, accent: Int) {
        glow?.glowColor = coverTint ?: accent
        label?.setTextColor(theme.colors.onBackground)
        label?.typeface = theme.typeface(ThemeApplier.Slot.DISPLAY)
    }

    override fun onProgress(positionMs: Long) {
        glow?.amplitude = ctx.amplitudeAt(positionMs)
    }

    override fun onPlayingChanged(playing: Boolean) { glow?.setPlaying(playing) }

    override fun buildDock(expanded: Boolean): DockSpec {
        val i = ctx.info()
        val chips = if (!expanded) emptyList() else buildList {
            add(DockChip("speed", label = i.speedLabel, description = "Kecepatan putar") { ctx.perform(StageAction.SPEED) })
            add(DockChip("loop", label = i.loopLabel, description = "Mode ulang") { ctx.perform(StageAction.LOOP) })
            add(DockChip("ab", label = i.abLabel, selected = i.abActive, description = "Loop A-B") { ctx.perform(StageAction.AB) })
            add(DockChip("text", label = "Teks") { ctx.perform(StageAction.TRANSCRIPT) })
            add(DockChip("bookmark", label = "Bookmark") { ctx.perform(StageAction.BOOKMARK) })
            add(DockChip("note", label = DockLabels.note(true, i.positionMs)) { ctx.perform(StageAction.NOTE) })
            add(DockChip("notes", label = "Catatan") { ctx.perform(StageAction.NOTES) })
            addAll(DockLabels.pins(i.pinned, ctx))
        }
        return DockSpec(expandable = true, chips = chips, showWaveform = true, showFilmstrip = expanded)
    }

    override fun scrubberMarkers(): List<Long> = ctx.noteMarkersMs()

    override fun onStateChanged(state: StageState) {
        glow?.setPlaying(state == StageState.PLAYING || (ctx.player.isPlaying && state == StageState.IDLE))
    }
}
