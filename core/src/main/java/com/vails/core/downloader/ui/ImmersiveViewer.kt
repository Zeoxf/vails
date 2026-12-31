package com.vails.core.downloader.ui

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.*
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.*
import android.widget.*
import com.vails.core.R
import com.vails.core.downloader.DownloadEntry
import com.vails.core.downloader.DownloadMime
import com.vails.core.ui.*
import com.vails.core.viewer.PlayerController
import com.vails.core.viewer.TimeLabel
import com.vails.core.viewer.stage.CoverColor
import kotlin.concurrent.thread

/** Pratinjau layar penuh dari kartu antrean. Memakai [PlayerController]; engine unduhan tidak disentuh. */
class Action(val icon: Int, val label: String, val closesViewer: Boolean = false, val run: () -> Unit)

class ImmersiveViewer(
    private val activity: Activity,
    private val entry: DownloadEntry,
    private val provider: String,
    private val actions: List<Action>,
) : PlayerController.Listener {
    private val source = entry.outputUri.orEmpty()
    private val uri = Uri.parse(source)
    private val name = entry.outputName ?: entry.fileName
    private val mime = DownloadMime.forName(name) ?: activity.contentResolver.getType(uri).orEmpty()
    private val isImage = mime.startsWith("image/")
    private val isVideo = mime.startsWith("video/")
    private val dialog = Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar)
    private val favorites = activity.getSharedPreferences("vails_favorites", Context.MODE_PRIVATE)
    private var player: PlayerController? = null
    private var surface: Surface? = null
    private val ui = activity.getSharedPreferences("vails_ui", Context.MODE_PRIVATE)
    private var muted = ui.getBoolean("viewer_muted", false)
    private var resumeOnShow = false
    private var tint = 0xFF4EE6D8.toInt()
    private lateinit var card: View

    private fun dp(v: Int) = Ui.dp(activity, v)
    private fun toast(msg: String) = VailsToast.show(activity, msg)

    private val handler = Handler(Looper.getMainLooper())
    private val glow = object : View(activity) {
        private val paint = Paint()
        override fun onDraw(canvas: Canvas) {
            paint.shader = RadialGradient(
                width / 2f, height / 2f, maxOf(width, height, 1) * 0.7f,
                (tint and 0x00FFFFFF) or 0x40000000, tint and 0x00FFFFFF, Shader.TileMode.CLAMP,
            )
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        }
    }
    private val panel = object : LinearLayout(activity) {
        override fun onWindowVisibilityChanged(visibility: Int) {
            super.onWindowVisibilityChanged(visibility)
            if (visibility != View.VISIBLE) {
                if (player?.isPlaying == true) resumeOnShow = true
                player?.pause()
            } else if (resumeOnShow) {
                resumeOnShow = false
                player?.play()
            }
        }
    }
    private val stage = FrameLayout(activity)
    private val playButton = icon(R.drawable.ic_line_pause, "Putar atau jeda") {
        player?.toggle()
        scheduleHide()
    }
    private val seek = SeekBar(activity)
    private val time = text("0:00 / 0:00", 11f, MUTED)
    private val hide = Runnable { playButton.animate().alpha(0f).withEndAction { playButton.visibility = View.GONE }.setDuration(200).start() }

    private fun text(value: CharSequence, size: Float, color: Int = Color.WHITE) = TextView(activity).apply {
        text = value
        textSize = size
        setTextColor(color)
    }

    private fun box(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun icon(res: Int, label: String, onClick: () -> Unit) = ImageView(activity).apply {
        setImageResource(res)
        setColorFilter(Color.WHITE)
        contentDescription = label
        scaleType = ImageView.ScaleType.CENTER
        minimumWidth = dp(48)
        minimumHeight = dp(48)
        setOnClickListener { onClick() }
    }

    fun dismiss() = dialog.dismiss()

    fun show(from: View) {
        card = from
        panel.orientation = LinearLayout.VERTICAL
        panel.background = box(0xFF0D1220.toInt(), 18).apply { setStroke(dp(1), 0x264EE6D8) }
        panel.clipToOutline = true
        panel.isClickable = true

        val header = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(4), dp(6))
            addView(text("A", 15f, ACCENT).apply { gravity = Gravity.CENTER; background = box(0xFF17263A.toInt(), 18) }, dp(36), dp(36))
            addView(text("(disamarkan)", 14f).apply { setPadding(dp(10), 0, 0, 0) }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(icon(R.drawable.ic_line_close, "Tutup") { close() })
        }

        stage.setBackgroundColor(0xFF080B14.toInt())
        stage.addView(glow, -1, -1)
        playButton.background = box(0x990D1220.toInt(), 28)
        stage.addView(playButton, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER))
        playButton.visibility = View.GONE
        stage.setOnClickListener {
            if (player == null) return@setOnClickListener
            if (playButton.visibility == View.VISIBLE) {
                handler.removeCallbacks(hide)
                hide.run()
            } else {
                showPlayButton()
            }
        }

        val mute = icon(if (muted) R.drawable.ic_line_volume_off else R.drawable.ic_line_volume_on, if (muted) "Bunyikan" else "Bisukan") {}
        mute.setOnClickListener {
            muted = !muted
            ui.edit().putBoolean("viewer_muted", muted).apply()
            player?.setMuted(muted)
            mute.setImageResource(if (muted) R.drawable.ic_line_volume_off else R.drawable.ic_line_volume_on)
            mute.contentDescription = if (muted) "Bunyikan" else "Bisukan"
        }
        seek.progressTintList = ColorStateList.valueOf(ACCENT)
        seek.thumbTintList = ColorStateList.valueOf(ACCENT)
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, value: Int, fromUser: Boolean) {
                if (fromUser) player?.seekTo(value)
            }
            override fun onStartTrackingTouch(s: SeekBar) = Unit
            override fun onStopTrackingTouch(s: SeekBar) = Unit
        })
        val playback = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), 0)
            val timeline = if (isImage) View.INVISIBLE else View.VISIBLE
            addView(seek.apply { visibility = timeline }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(time.apply { visibility = timeline })
            addView(mute.apply { visibility = timeline })
            addView(icon(R.drawable.ic_line_menu, "Aksi media") { showActions() })
        }

        panel.addView(header)
        panel.addView(stage, -1, mediaHeight(1f))
        panel.addView(playback)

        val frame = FrameLayout(activity).apply {
            fitsSystemWindows = true
            setOnClickListener { close() }
            addView(panel, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply { setMargins(dp(16), dp(20), dp(16), dp(12)) })
        }
        dialog.setContentView(frame)
        dialog.window?.apply {
            setLayout(-1, -1)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.88f)
        }
        dialog.setOnKeyListener { _, key, event ->
            if (key == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) close()
            key == KeyEvent.KEYCODE_BACK
        }
        dialog.setOnDismissListener {
            handler.removeCallbacks(hide)
            player?.let {
                if (it.positionMs > 0) positions[source] = it.positionMs
                it.release()
            }
            surface?.release()
            player = null
            VailsToast.overlayOn(null)
        }
        dialog.show()
        VailsToast.overlayOn(dialog.window?.decorView as? ViewGroup)
        morph(panel, opening = true)

        loadMedia()
        Preview.fetch(activity, source) { result ->
            val bitmap = result.bitmap
            if (!dialog.isShowing || bitmap == null) return@fetch
            if (!isImage && !isVideo) {
                stage.addView(ImageView(activity).apply { setImageBitmap(bitmap) }, 1, FrameLayout.LayoutParams(-1, -1))
            }
            val n = CoverColor.SAMPLE
            val pixels = IntArray(n * n)
            Bitmap.createScaledBitmap(bitmap, n, n, true).getPixels(pixels, 0, n, 0, 0, n, n)
            val color = CoverColor.dominant(pixels) ?: return@fetch
            ValueAnimator.ofArgb(tint, color).setDuration(600).apply {
                addUpdateListener { tint = it.animatedValue as Int; glow.invalidate() }
                start()
            }
        }
    }

    /** Tinggi media mengikuti rasio asli, dibatasi agar header dan bagian bawah tetap terlihat. */
    private fun mediaHeight(ratio: Float): Int {
        val screen = activity.resources.displayMetrics
        val limit = minOf((screen.heightPixels * 0.58f).toInt(), screen.heightPixels - dp(230))
        return ((screen.widthPixels - dp(32)) / ratio).toInt().coerceIn(minOf(dp(160), limit), limit)
    }

    /** Sesuaikan area media dengan ukuran asli; hasilnya ukuran media yang pas tanpa terpotong. */
    private fun fit(view: View?, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val h = mediaHeight(width.toFloat() / height)
        stage.layoutParams = stage.layoutParams.also { it.height = h }
        val scale = minOf((activity.resources.displayMetrics.widthPixels - dp(32)).toFloat() / width, h.toFloat() / height)
        view?.layoutParams = FrameLayout.LayoutParams((width * scale).toInt(), (height * scale).toInt(), Gravity.CENTER)
    }

    private fun showPlayButton() {
        playButton.animate().cancel()
        playButton.alpha = 1f
        playButton.visibility = View.VISIBLE
        scheduleHide()
    }

    private fun scheduleHide() {
        handler.removeCallbacks(hide)
        handler.postDelayed(hide, 2500)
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
        morph(panel, opening = false)
    }

    private fun loadMedia() {
        if (isImage) {
            val image = ImageView(activity).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
            stage.addView(image, 1, FrameLayout.LayoutParams(-1, -1))
            thread {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                val bitmap = runCatching {
                    activity.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                    val options = BitmapFactory.Options().apply { inSampleSize = (maxOf(bounds.outWidth, bounds.outHeight) / 2048 + 1) }
                    activity.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
                }.getOrNull()
                activity.runOnUiThread {
                    if (bitmap == null) return@runOnUiThread onError("Pratinjau tidak tersedia")
                    image.setImageBitmap(bitmap)
                    fit(image, bounds.outWidth, bounds.outHeight)
                }
            }
            return
        }
        val controller = PlayerController(activity, this).also { player = it }
        controller.changeLoopMode(PlayerController.LoopMode.ONE)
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
        stage.addView(texture, 1, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
    }

    override fun onPrepared(durationMs: Int, videoWidth: Int, videoHeight: Int) {
        seek.max = durationMs
        onProgress(0)
        val texture = (0 until stage.childCount).map { stage.getChildAt(it) }.firstOrNull { it is TextureView }
        fit(texture, videoWidth, videoHeight)
        player?.setMuted(muted)
        player?.play()
    }

    override fun onProgress(positionMs: Int) {
        seek.progress = positionMs
        time.text = "${TimeLabel.clock(positionMs.toLong())} / ${TimeLabel.clock(seek.max.toLong())}"
    }

    override fun onPlayingChanged(playing: Boolean) {
        playButton.setImageResource(if (playing) R.drawable.ic_line_pause else R.drawable.ic_line_play)
    }

    override fun onSeekComplete(positionMs: Int) = onProgress(positionMs)

    /** Cadangan bila perangkat tetap melaporkan selesai saat mode ulang. */
    override fun onCompleted() {
        player?.seekTo(0)
        player?.play()
    }

    override fun onError(message: String) {
        playButton.visibility = View.GONE
        stage.addView(text(message, 14f).apply { gravity = Gravity.CENTER }, -1, -1)
    }

    private fun showActions() {
        val sheet = Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar)
        val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(8), dp(8), dp(16)) }
        list.addView(View(activity).apply { background = box(0xFF5A616E.toInt(), 2) },
            LinearLayout.LayoutParams(dp(36), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(8) })
        fun row(action: Action) = list.addView(LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(52)
            setPadding(dp(16), 0, dp(16), 0)
            addView(ImageView(activity).apply { setImageResource(action.icon); setColorFilter(Color.WHITE) }, dp(24), dp(24))
            addView(text(action.label, 15f).apply { setPadding(dp(18), 0, 0, 0) })
            setOnClickListener {
                sheet.dismiss()
                if (action.closesViewer) dialog.dismiss()
                action.run()
            }
        })
        val saved = favorites.getBoolean(entry.id, false)
        row(Action(if (saved) R.drawable.ic_line_heart_filled else R.drawable.ic_line_heart, if (saved) "Hapus favorit" else "Favorit") {
            favorites.edit().putBoolean(entry.id, !saved).apply()
            panel.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            toast(if (saved) "Dihapus dari favorit" else "Ditambahkan ke favorit")
        })
        row(Action(R.drawable.ic_line_info, "Lihat detail") { showDetails() })
        actions.forEach { row(it) }

        /** Geser ke bawah dari posisi paling atas untuk menutup. */
        val scroll = object : ScrollView(activity) {
            var startY = 0f
            override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
                if (e.actionMasked == MotionEvent.ACTION_DOWN) startY = e.rawY
                val pull = e.actionMasked == MotionEvent.ACTION_MOVE && scrollY == 0 && e.rawY - startY > dp(12)
                return pull || super.onInterceptTouchEvent(e)
            }
            override fun onTouchEvent(e: MotionEvent): Boolean {
                val dy = e.rawY - startY
                if (scrollY == 0 && dy > 0) {
                    translationY = if (e.actionMasked == MotionEvent.ACTION_MOVE) dy else 0f
                    if (e.actionMasked == MotionEvent.ACTION_UP && dy > dp(90)) sheet.dismiss()
                    return true
                }
                return super.onTouchEvent(e)
            }
        }
        scroll.background = box(0xFF1C1E24.toInt(), 24)
        scroll.addView(list)
        val limit = (activity.resources.displayMetrics.heightPixels * 0.7f).toInt()
        val host = FrameLayout(activity).apply {
            fitsSystemWindows = true
            setOnClickListener { sheet.dismiss() }
            addView(scroll, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        }
        sheet.setContentView(host)
        sheet.window?.apply {
            setLayout(-1, -1)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.45f)
        }
        sheet.show()
        scroll.post {
            if (scroll.height > limit) scroll.layoutParams = scroll.layoutParams.also { it.height = limit }
            scroll.translationY = scroll.height.toFloat()
            scroll.alpha = 0f
            scroll.animate().translationY(0f).alpha(1f).setDuration(220).start()
        }
    }

    private fun showDetails() {
        val sheet = VailsSheet(activity, "Detail media")
        val body = sheet.text("Membaca…")
        sheet.show()
        thread {
            val rows = mutableListOf(
                "Nama: ${Redaction.name(activity, name)}", "Format: $mime",
                "Provider: $provider", "Status: ${entry.status.label}",
            )
            runCatching {
                activity.contentResolver.openAssetFileDescriptor(uri, "r")?.use { if (it.length > 0) rows += "Ukuran: ${DownloadFormat.bytes(it.length)}" }
            }
            val extractor = MediaExtractor()
            runCatching {
                extractor.setDataSource(activity, uri, null)
                for (i in 0 until extractor.trackCount) {
                    val f = extractor.getTrackFormat(i)
                    rows += "Codec: ${f.getString(MediaFormat.KEY_MIME)}"
                    if (f.containsKey(MediaFormat.KEY_WIDTH)) rows += "Resolusi: ${f.getInteger(MediaFormat.KEY_WIDTH)}×${f.getInteger(MediaFormat.KEY_HEIGHT)}"
                    runCatching { if (f.containsKey(MediaFormat.KEY_FRAME_RATE)) rows += "Frame rate: ${f.getInteger(MediaFormat.KEY_FRAME_RATE)} fps" }
                    if (f.containsKey(MediaFormat.KEY_DURATION)) rows += "Durasi: ${TimeLabel.clock(f.getLong(MediaFormat.KEY_DURATION) / 1000)}"
                }
            }
            extractor.release()
            if (isImage) {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                runCatching { activity.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) } }
                if (o.outWidth > 0) rows += "Resolusi: ${o.outWidth}×${o.outHeight}"
            }
            activity.runOnUiThread { body.text = rows.distinct().joinToString("\n") }
        }
    }

    private companion object {
        const val ACCENT = 0xFF4EE6D8.toInt()
        const val MUTED = 0xFF9AA6BC.toInt()
        val positions = HashMap<String, Int>()
    }
}
