package com.vails.core.viewer.stage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import com.vails.contract.AssetKind
import com.vails.contract.MediaAsset
import com.vails.contract.ThemeColors
import com.vails.core.R
import com.vails.core.viewer.glass.GlassStyle
import kotlin.math.max
import kotlin.math.min

/** Stage foto: ImageView + zoom 1×–8×, radar, curtain A/B (dikelola host), Snapshot. */
class PhotoStage(private val ctx: StageContext) : StageRenderer {

    override val kind = AssetKind.PHOTO
    override val maxZoom = 8f

    private var imageView: ImageView? = null

    /** Bitmap terdekode (sudah diputar menurut EXIF); null sampai siap. */
    var bitmap: Bitmap? = null
        private set

    override fun attach(host: ViewGroup, asset: MediaAsset) {
        val uri = Uri.parse(asset.uri)
        val gen = ctx.generation
        val iv = ImageView(ctx.activity).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        imageView = iv
        host.addView(iv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        ctx.runBackground {
            val bmp = decode(ctx.activity, uri)
            ctx.runOnUi {
                if (!ctx.isAlive(gen)) return@runOnUi
                if (bmp == null) {
                    ctx.showState("Gambar tidak bisa dimuat. Berkas mungkin rusak atau formatnya tidak didukung.", true)
                } else {
                    bitmap = bmp
                    iv.setImageBitmap(bmp)
                    ctx.hideState()
                    ctx.onPhotoReady(radarSample(bmp))
                }
            }
        }
    }

    override fun detach() {
        imageView = null
        bitmap = null
    }

    override fun accent(colors: ThemeColors): Int = GlassStyle.accentFor(kind, colors)

    override fun buildDock(expanded: Boolean): DockSpec {
        val i = ctx.info()
        if (i.comparing) {
            val chips = listOf(
                DockChip("cmode", label = i.compareModeLabel) { ctx.perform(StageAction.COMPARE_MODE) },
                DockChip("cswap", label = "Tukar A/B") { ctx.perform(StageAction.COMPARE_SWAP) },
                DockChip("snapshot", label = "Snapshot") { ctx.perform(StageAction.SNAPSHOT) },
                DockChip("cclose", label = "Tutup") { ctx.perform(StageAction.COMPARE_CLOSE) },
            )
            return DockSpec(expandable = false, chips = chips, showSeek = false, showTransport = false)
        }
        val chips = buildList {
            add(DockChip("fit", label = "Fit", enabled = i.zoomed, description = "Kembali ke Fit") { ctx.perform(StageAction.FIT) })
            add(DockChip("loupe", label = "Loupe") { ctx.perform(StageAction.LOUPE) })
            add(DockChip("compare", label = "Bandingkan") { ctx.perform(StageAction.COMPARE) })
            add(DockChip("snapshot", label = "Snapshot") { ctx.perform(StageAction.SNAPSHOT) })
            add(DockChip("note", label = DockLabels.note(false, 0L)) { ctx.perform(StageAction.NOTE) })
            add(DockChip("notes", label = "Catatan") { ctx.perform(StageAction.NOTES) })
            addAll(DockLabels.pins(i.pinned, ctx))
        }
        return DockSpec(expandable = false, chips = chips, showSeek = false, showTransport = false)
    }

    override fun scrubberMarkers(): List<Long> = emptyList()

    override fun onStateChanged(state: StageState) = Unit

    companion object {
        private const val MAX_PHOTO_EDGE = 2560

        /** Dekode berbatas (sisi terpanjang ≤ 2560px) + putar sesuai EXIF. Panggil dari thread kerja. */
        fun decode(context: Context, uri: Uri): Bitmap? = try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / sample > MAX_PHOTO_EDGE) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            val degrees = try {
                context.contentResolver.openInputStream(uri)?.use { s ->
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

        /** Sampel ≤ 256px untuk radar zoom (§9 performa). */
        fun radarSample(b: Bitmap): Bitmap {
            val s = min(1f, 256f / max(b.width, b.height))
            return if (s >= 1f) b else Bitmap.createScaledBitmap(b, max(1, (b.width * s).toInt()), max(1, (b.height * s).toInt()), true)
        }
    }
}
