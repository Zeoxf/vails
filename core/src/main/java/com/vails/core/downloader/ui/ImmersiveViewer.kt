package com.vails.core.downloader.ui

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.*
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.view.*
import android.widget.*
import com.vails.core.downloader.DownloadEntry
import com.vails.core.downloader.DownloadMime
import com.vails.core.ui.*
import com.vails.core.viewer.PlayerController
import com.vails.core.viewer.TimeLabel
import com.vails.core.viewer.stage.CoverColor
import kotlin.concurrent.thread

/** Pratinjau layar penuh dari kartu antrean. Memakai [PlayerController]; engine unduhan tidak disentuh. */
class ImmersiveViewer(
    private val activity: Activity,
    private val entry: DownloadEntry,
    private val provider: String,
    private val onOpen: () -> Unit,
    private val onShare: () -> Unit,
    private val onCopyUrl: () -> Unit,
    private val onRemove: () -> Unit,
) : PlayerController.Listener {
    private val source = entry.outputUri.orEmpty()
    private val uri = Uri.parse(source)
    private val name = entry.outputName ?: entry.fileName
    private val mime = DownloadMime.forName(name) ?: activity.contentResolver.getType(uri).orEmpty()
    private val isImage = mime.startsWith("image/")
    private val isVideo = mime.startsWith("video/")
    private val dialog = Dialog(activity, android.R.style.Theme_Black_NoTitleBar)
    private val favorites = activity.getSharedPreferences("vails_favorites", Context.MODE_PRIVATE)
    private var player: PlayerController? = null
    private var surface: Surface? = null
    private var muted = false
    private var tint = 0xFF4EE6D8.toInt()
    private lateinit var card: View

    private fun dp(v: Int) = Ui.dp(activity, v)
    private fun toast(msg: String) = VailsToast.show(activity, msg)

    private val root = object : LinearLayout(activity) {
        override fun onWindowVisibilityChanged(visibility: Int) {
            super.onWindowVisibilityChanged(visibility)
            if (visibility != View.VISIBLE) player?.pause()
        }
    }
    private val glow = object : View(activity) {
        private val paint = Paint()
        override fun onDraw(canvas: Canvas) {
            listOf(Triple(0.1f, 0.2f, tint), Triple(0.95f, 0.55f, tint), Triple(0.3f, 0.95f, 0xFF7C4DFF.toInt()))
                .forEach { (x, y, color) ->
                    paint.shader = RadialGradient(
                        width * x, height * y, width.coerceAtLeast(1) * 0.9f,
                        (color and 0x00FFFFFF) or 0x55000000, color and 0x00FFFFFF, Shader.TileMode.CLAMP,
                    )
                    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
                }
        }
    }
    private val stage = FrameLayout(activity)
    private val controls = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
    private val playButton = button("Jeda") { player?.toggle() }
    private val seek = SeekBar(activity)
    private val time = text("", 12f)

    private fun text(value: CharSequence, size: Float, color: Int = Color.WHITE) = TextView(activity).apply {
        text = value
        textSize = size
        setTextColor(color)
    }

    private fun glass(radius: Int) = GradientDrawable().apply {
        setColor(0xE6121826.toInt())
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(1), 0x334EE6D8)
    }

    private fun button(label: String, onClick: () -> Unit) = text(label, 14f, 0xFF4EE6D8.toInt()).apply {
        gravity = Gravity.CENTER
        minHeight = dp(48)
        minWidth = dp(56)
        setPadding(dp(8), 0, dp(8), 0)
        setOnClickListener { onClick() }
    }

    fun show(from: View) {
        card = from
        root.orientation = LinearLayout.VERTICAL
        root.fitsSystemWindows = true
        val title = Redaction.name(activity, name)
        val header = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(8), dp(6), dp(8))
            addView(text(provider.take(1).uppercase(), 16f).apply { gravity = Gravity.CENTER; background = glass(20) }, dp(40), dp(40))
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), 0, 0, 0)
                addView(text(title, 15f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                addView(text(provider, 12f, 0xFFC9C2FF.toInt()))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(button("⋮") { showMenu() })
            addView(button("✕") { close() })
        }
        controls.addView(playButton)
        controls.addView(seek, LinearLayout.LayoutParams(0, -2, 1f))
        controls.addView(time)
        controls.addView(button("Bisukan") {}.apply {
            setOnClickListener { muted = !muted; player?.setMuted(muted); text = if (muted) "Suara" else "Bisukan" }
        })
        controls.visibility = if (isImage) View.GONE else View.VISIBLE
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, value: Int, fromUser: Boolean) { if (fromUser) player?.seekTo(value) }
            override fun onStartTrackingTouch(s: SeekBar) = Unit
            override fun onStopTrackingTouch(s: SeekBar) = Unit
        })
        val footer = text("", 13f, 0xFFD7DCE5.toInt()).apply { setPadding(dp(16), dp(8), dp(16), dp(14)) }
        root.addView(header)
        root.addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(controls)
        root.addView(footer)
        stage.setOnClickListener {
            val showNow = controls.alpha < 0.5f
            controls.animate().alpha(if (showNow) 1f else 0f).withStartAction { if (showNow) controls.visibility = if (isImage) View.GONE else View.VISIBLE }
                .withEndAction { if (!showNow) controls.visibility = View.INVISIBLE }.setDuration(180).start()
        }

        val frame = FrameLayout(activity).apply { setBackgroundColor(0xFF080B14.toInt()); addView(glow); addView(root) }
        dialog.setContentView(frame)
        dialog.setOnKeyListener { _, key, event ->
            if (key == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) close()
            key == KeyEvent.KEYCODE_BACK
        }
        dialog.setOnDismissListener {
            player?.let { if (it.positionMs > 0) positions[source] = it.positionMs; it.release() }
            surface?.release()
            player = null
            VailsToast.overlayOn(null)
        }
        dialog.show()
        VailsToast.overlayOn(dialog.window?.decorView as? ViewGroup)
        morph(frame, opening = true)
        loadMedia()

        Preview.fetch(activity, source) { info ->
            if (!dialog.isShowing) return@fetch
            footer.text = listOfNotNull(
                if (isImage) null else "Audio: ${if (isVideo) "trek video" else name.substringAfterLast('.').uppercase()}",
                "$provider • ${name.substringAfterLast('.', "").uppercase()} • ${entry.status.label}",
                info.label.takeIf { it.isNotEmpty() },
            ).joinToString("\n")
            val bitmap = info.bitmap ?: return@fetch
            if (!isImage && !isVideo) stage.addView(ImageView(activity).apply { setImageBitmap(bitmap) }, 0, FrameLayout.LayoutParams(-1, -1))
            val small = Bitmap.createScaledBitmap(bitmap, CoverColor.SAMPLE, CoverColor.SAMPLE, true)
            val pixels = IntArray(CoverColor.SAMPLE * CoverColor.SAMPLE)
            small.getPixels(pixels, 0, CoverColor.SAMPLE, 0, 0, CoverColor.SAMPLE, CoverColor.SAMPLE)
            val color = CoverColor.dominant(pixels) ?: return@fetch
            ValueAnimator.ofArgb(tint, color).setDuration(600).apply {
                addUpdateListener { tint = it.animatedValue as Int; glow.invalidate() }
                start()
            }
        }
    }

    /** Membesar dari posisi kartu, atau mengecil kembali ke sana. */
    private fun morph(view: View, opening: Boolean) {
        view.post {
            val at = IntArray(2).also { card.getLocationOnScreen(it) }
            val sx = card.width.toFloat() / view.width.coerceAtLeast(1)
            val sy = card.height.toFloat() / view.height.coerceAtLeast(1)
            view.pivotX = 0f
            view.pivotY = 0f
            if (opening) {
                view.scaleX = sx; view.scaleY = sy; view.translationX = at[0].toFloat(); view.translationY = at[1].toFloat(); view.alpha = 0f
                view.animate().scaleX(1f).scaleY(1f).translationX(0f).translationY(0f).alpha(1f).setDuration(260).start()
            } else {
                view.animate().scaleX(sx).scaleY(sy).translationX(at[0].toFloat()).translationY(at[1].toFloat()).alpha(0f)
                    .setDuration(220).withEndAction { dialog.dismiss() }.start()
            }
        }
    }

    private fun close() {
        player?.pause()
        morph(root.parent as View, opening = false)
    }

    private fun loadMedia() {
        if (isImage) {
            val image = ImageView(activity).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
            stage.addView(image, -1, -1)
            thread {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                val bitmap = runCatching {
                    activity.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                    val options = BitmapFactory.Options().apply { inSampleSize = (maxOf(bounds.outWidth, bounds.outHeight) / 2048 + 1) }
                    activity.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
                }.getOrNull()
                activity.runOnUiThread { if (bitmap != null) image.setImageBitmap(bitmap) else onError("Pratinjau tidak tersedia") }
            }
            return
        }
        val controller = PlayerController(activity, this).also { player = it }
        if (!isVideo) {
            controller.load(uri, null, positions[source] ?: 0)
            return
        }
        val texture = TextureView(activity)
        texture.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                val s = Surface(st).also { surface = it }
                controller.load(uri, s, positions[source] ?: 0)
            }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = Unit
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                controller.attachSurface(null)
                return true
            }
        }
        stage.addView(texture, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
    }

    override fun onPrepared(durationMs: Int, videoWidth: Int, videoHeight: Int) {
        seek.max = durationMs
        if (videoWidth > 0 && videoHeight > 0) {
            val scale = minOf(stage.width.toFloat() / videoWidth, stage.height.toFloat() / videoHeight)
            (0 until stage.childCount).map { stage.getChildAt(it) }.filterIsInstance<TextureView>().forEach {
                it.layoutParams = FrameLayout.LayoutParams((videoWidth * scale).toInt(), (videoHeight * scale).toInt(), Gravity.CENTER)
            }
        }
        player?.setMuted(muted)
        player?.play()
    }
    override fun onProgress(positionMs: Int) {
        seek.progress = positionMs
        time.text = TimeLabel.clock(positionMs.toLong())
    }
    override fun onPlayingChanged(playing: Boolean) { playButton.text = if (playing) "Jeda" else "Putar" }
    override fun onSeekComplete(positionMs: Int) = onProgress(positionMs)
    override fun onCompleted() { positions.remove(source) }
    override fun onError(message: String) {
        controls.visibility = View.GONE
        stage.addView(text(message, 14f).apply { gravity = Gravity.CENTER }, -1, -1)
    }

    private fun showMenu() {
        val parent = root.parent as FrameLayout
        val shade = FrameLayout(activity)
        val panel = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; background = glass(18); setPadding(dp(8), dp(6), dp(8), dp(6)) }
        fun item(label: String, run: () -> Unit) =
            panel.addView(button(label) { parent.removeView(shade); run() }.apply { gravity = Gravity.CENTER_VERTICAL; setTextColor(Color.WHITE) }, -1, -2)
        val favorite = favorites.getBoolean(entry.id, false)
        item(if (favorite) "★  Hapus favorit" else "☆  Favorit") {
            favorites.edit().putBoolean(entry.id, !favorite).apply()
            root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            toast(if (favorite) "Dihapus dari favorit" else "Ditambahkan ke favorit")
        }
        item("↗  Bagikan", onShare)
        item("▶  Buka media") { dialog.dismiss(); onOpen() }
        item("⤓  Simpan ke galeri") { saveToGallery() }
        item("⧉  Salin nama file") {
            (activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                .setPrimaryClip(ClipData.newPlainText("Vails", Redaction.name(activity, name)))
            toast("Nama disalin")
        }
        item("🔗  Salin URL sumber", onCopyUrl)
        item("ⓘ  Detail media") { showDetails() }
        item("✕  Hapus dari antrean") {
            VailsSheet(activity, "Hapus dari antrean?").apply {
                button("Hapus") { this@ImmersiveViewer.dialog.dismiss(); onRemove() }
                button("Batal") {}
            }.show()
        }
        shade.setOnClickListener { parent.removeView(shade) }
        shade.addView(panel, FrameLayout.LayoutParams(dp(230), -2, Gravity.TOP or Gravity.END).apply { setMargins(0, dp(64), dp(12), 0) })
        parent.addView(shade)
        panel.alpha = 0f
        panel.scaleX = 0.92f
        panel.scaleY = 0.92f
        panel.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(150).start()
    }

    private fun saveToGallery() {
        if (uri.authority == MediaStore.AUTHORITY) return toast("Sudah tersimpan di galeri")
        if (Build.VERSION.SDK_INT < 29) return toast("Perlu Android 10 ke atas; gunakan Bagikan")
        thread {
            val ok = runCatching {
                val (collection, folder) = when {
                    isImage -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_PICTURES
                    isVideo -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_MOVIES
                    else -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_MUSIC
                }
                val resolver = activity.contentResolver
                val target = resolver.insert(collection, ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/Vails")
                })!!
                try {
                    resolver.openInputStream(uri)!!.use { input -> resolver.openOutputStream(target)!!.use { input.copyTo(it) } }
                } catch (e: Exception) {
                    resolver.delete(target, null, null)
                    throw e
                }
            }.isSuccess
            activity.runOnUiThread { toast(if (ok) "Disimpan ke galeri" else "Gagal menyimpan") }
        }
    }

    private fun showDetails() {
        val sheet = VailsSheet(activity, "Detail media")
        val body = sheet.text("Membaca…")
        sheet.show()
        thread {
            val rows = mutableListOf("Nama: ${Redaction.name(activity, name)}", "Format: $mime", "Provider: $provider", "Status: ${entry.status.label}")
            rows += "Lokasi: " + if (uri.authority == MediaStore.AUTHORITY) "Galeri (MediaStore), folder Vails" else "Penyimpanan aplikasi Vails"
            runCatching {
                activity.contentResolver.openAssetFileDescriptor(uri, "r")?.use { if (it.length > 0) rows += "Ukuran: ${DownloadFormat.bytes(it.length)}" }
            }
            val extractor = MediaExtractor()
            runCatching {
                extractor.setDataSource(activity, uri, null)
                for (i in 0 until extractor.trackCount) {
                    val f = extractor.getTrackFormat(i)
                    val type = f.getString(MediaFormat.KEY_MIME).orEmpty()
                    rows += "Codec: $type"
                    if (f.containsKey(MediaFormat.KEY_WIDTH)) rows += "Resolusi: ${f.getInteger(MediaFormat.KEY_WIDTH)}×${f.getInteger(MediaFormat.KEY_HEIGHT)}"
                    runCatching { if (f.containsKey(MediaFormat.KEY_FRAME_RATE)) rows += "Frame rate: ${f.getInteger(MediaFormat.KEY_FRAME_RATE)} fps" }
                    if (f.containsKey(MediaFormat.KEY_DURATION) && type.startsWith("video")) rows += "Durasi: ${TimeLabel.clock(f.getLong(MediaFormat.KEY_DURATION) / 1000)}"
                }
            }
            extractor.release()
            if (isImage) {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                runCatching { activity.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) } }
                if (o.outWidth > 0) rows += "Resolusi: ${o.outWidth}×${o.outHeight}"
            }
            activity.runOnUiThread { body.text = rows.joinToString("\n") }
        }
    }

    private companion object {
        val positions = HashMap<String, Int>()
    }
}
