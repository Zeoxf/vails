package com.vails.core.downloader.ui

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.*
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.MediaStore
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
class ImmersiveViewer(
    private val activity: Activity,
    private val entry: DownloadEntry,
    private val provider: String,
    private val onShare: () -> Unit,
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
    private var muted = false
    private var tint = 0xFF4EE6D8.toInt()
    private lateinit var card: View

    private fun dp(v: Int) = Ui.dp(activity, v)
    private fun toast(msg: String) = VailsToast.show(activity, msg)

    private val handler = Handler(Looper.getMainLooper())
    private var completed = false
    private val facts = linkedMapOf<String, String>()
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
            if (visibility != View.VISIBLE) player?.pause()
        }
    }
    private val stage = FrameLayout(activity)
    private val playButton = icon(R.drawable.ic_pause, "Putar atau jeda") {
        completed = false
        player?.toggle()
        scheduleHide()
    }
    private val seek = SeekBar(activity)
    private val time = text("0:00 / 0:00", 11f, MUTED)
    private val info = text("", 12f, MUTED)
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

    fun show(from: View) {
        card = from
        panel.orientation = LinearLayout.VERTICAL
        panel.background = box(0xFF0D1220.toInt(), 18).apply { setStroke(dp(1), 0x264EE6D8) }
        panel.clipToOutline = true
        panel.isClickable = true

        val header = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(4), dp(6))
            addView(text(provider.take(1).uppercase(), 15f, ACCENT).apply { gravity = Gravity.CENTER; background = box(0xFF17263A.toInt(), 18) }, dp(36), dp(36))
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), 0, 0, 0)
                addView(text(Redaction.name(activity, name), 14f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                addView(text("$provider · ${name.substringAfterLast('.', "").uppercase()}", 12f, MUTED).apply { maxLines = 1 })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(icon(R.drawable.ic_close, "Tutup") { close() })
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

        val mute = icon(R.drawable.ic_volume_on, "Bisukan") {}
        mute.setOnClickListener {
            muted = !muted
            player?.setMuted(muted)
            mute.setImageResource(if (muted) R.drawable.ic_volume_off else R.drawable.ic_volume_on)
            mute.contentDescription = if (muted) "Bunyikan" else "Bisukan"
        }
        seek.progressTintList = ColorStateList.valueOf(ACCENT)
        seek.thumbTintList = ColorStateList.valueOf(ACCENT)
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, value: Int, fromUser: Boolean) {
                if (fromUser) { completed = false; player?.seekTo(value) }
            }
            override fun onStartTrackingTouch(s: SeekBar) = Unit
            override fun onStopTrackingTouch(s: SeekBar) = Unit
        })
        val playback = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, dp(4), 0)
            addView(seek, LinearLayout.LayoutParams(0, -2, 1f))
            addView(time)
            addView(mute)
        }
        playback.visibility = if (isImage) View.GONE else View.VISIBLE

        var saved = favorites.getBoolean(entry.id, false)
        val favorite = icon(R.drawable.ic_bookmark, "Favorit") {}
        fun paintFavorite() {
            favorite.setColorFilter(if (saved) ACCENT else Color.WHITE)
            favorite.isSelected = saved
        }
        paintFavorite()
        favorite.setOnClickListener {
            saved = !saved
            favorites.edit().putBoolean(entry.id, saved).apply()
            paintFavorite()
            it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            toast(if (saved) "Ditambahkan ke favorit" else "Dihapus dari favorit")
        }
        val actions = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(4), dp(4))
            addView(info, LinearLayout.LayoutParams(0, -2, 1f))
            addView(favorite)
            addView(icon(R.drawable.ic_send, "Bagikan", onShare))
            addView(icon(R.drawable.ic_folder_open, "Buka lokasi file") { openLocation() })
        }

        panel.addView(header)
        panel.addView(stage, -1, mediaHeight(1f))
        panel.addView(playback)
        panel.addView(actions)

        val frame = FrameLayout(activity).apply {
            fitsSystemWindows = true
            setOnClickListener { close() }
            addView(panel, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply { setMargins(dp(20), dp(12), dp(20), dp(12)) })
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
                if (!completed && it.positionMs > 0) positions[source] = it.positionMs
                it.release()
            }
            surface?.release()
            player = null
            VailsToast.overlayOn(null)
        }
        dialog.show()
        VailsToast.overlayOn(dialog.window?.decorView as? ViewGroup)
        morph(panel, opening = true)

        runCatching {
            activity.contentResolver.openAssetFileDescriptor(uri, "r")?.use { if (it.length > 0) facts["size"] = DownloadFormat.bytes(it.length) }
        }
        showFacts()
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
        return ((screen.widthPixels - dp(40)) / ratio).toInt().coerceIn(minOf(dp(160), limit), limit)
    }

    /** Sesuaikan area media dengan ukuran asli; hasilnya ukuran media yang pas tanpa terpotong. */
    private fun fit(view: View?, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val h = mediaHeight(width.toFloat() / height)
        stage.layoutParams = stage.layoutParams.also { it.height = h }
        val scale = minOf((activity.resources.displayMetrics.widthPixels - dp(40)).toFloat() / width, h.toFloat() / height)
        view?.layoutParams = FrameLayout.LayoutParams((width * scale).toInt(), (height * scale).toInt(), Gravity.CENTER)
        facts["resolution"] = "$width×$height"
        showFacts()
    }

    private fun showFacts() {
        info.text = listOfNotNull(facts["size"], name.substringAfterLast('.', "").uppercase(), facts["resolution"], entry.status.label)
            .joinToString(" · ")
    }

    private fun showPlayButton() {
        playButton.animate().cancel()
        playButton.alpha = 1f
        playButton.visibility = View.VISIBLE
        scheduleHide()
    }

    private fun scheduleHide() {
        handler.removeCallbacks(hide)
        if (!completed) handler.postDelayed(hide, 2500)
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
        showPlayButton()
    }

    override fun onProgress(positionMs: Int) {
        seek.progress = positionMs
        time.text = "${TimeLabel.clock(positionMs.toLong())} / ${TimeLabel.clock(seek.max.toLong())}"
    }

    override fun onPlayingChanged(playing: Boolean) {
        playButton.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
    }

    override fun onSeekComplete(positionMs: Int) = onProgress(positionMs)

    /** Tanpa loop: berhenti di bingkai terakhir sampai pengguna memutar lagi. */
    override fun onCompleted() {
        completed = true
        positions.remove(source)
        onProgress(seek.max)
        onPlayingChanged(false)
        showPlayButton()
    }

    override fun onError(message: String) {
        playButton.visibility = View.GONE
        stage.addView(text(message, 14f).apply { gravity = Gravity.CENTER }, -1, -1)
    }

    private fun openLocation() {
        if (uri.authority != MediaStore.AUTHORITY || Build.VERSION.SDK_INT < 29) {
            return toast("Lokasi berkas ini tidak bisa dibuka dari pengelola berkas")
        }
        val folder = runCatching {
            activity.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.RELATIVE_PATH), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()?.trimEnd('/') ?: return toast("Folder tidak ditemukan")
        val document = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:$folder")
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(document, DocumentsContract.Document.MIME_TYPE_DIR)
        runCatching { activity.startActivity(view) }.onFailure { toast("Berkas ada di folder $folder") }
    }

    private companion object {
        const val ACCENT = 0xFF4EE6D8.toInt()
        const val MUTED = 0xFF9AA6BC.toInt()
        val positions = HashMap<String, Int>()
    }
}
