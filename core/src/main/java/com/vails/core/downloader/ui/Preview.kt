package com.vails.core.downloader.ui

import android.app.Activity
import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.VideoView
import com.vails.core.ui.Ui
import java.util.concurrent.Executors

/** Thumbnail antrean (gambar, durasi, ukuran) dan pratinjau yang langsung diputar. */
object Preview {
    class Info(val bitmap: Bitmap?, val label: String, val isImage: Boolean)

    private val cache = object : LruCache<String, Info>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: String, value: Info) = value.bitmap?.allocationByteCount ?: 1024
    }
    private const val MAX_WIDTH = 720
    private val io = Executors.newSingleThreadExecutor()

    fun bind(activity: Activity, image: ImageView, text: TextView, source: String) {
        // Sudah tampil atau sedang dimuat untuk view ini: jangan antrekan ulang.
        if (image.tag == source) {
            cache.get(source)?.let { show(image, text, it) }
            return
        }
        image.tag = source
        cache.get(source)?.let { return show(image, text, it) }
        image.setImageDrawable(null)
        text.text = ""
        io.execute {
            val info = load(activity, Uri.parse(source))
            cache.put(source, info)
            activity.runOnUiThread { if (image.tag == source) show(image, text, info) }
        }
    }

    private fun show(image: ImageView, text: TextView, info: Info) {
        image.setImageBitmap(info.bitmap)
        text.text = info.label
    }

    private fun load(activity: Activity, uri: Uri): Info {
        val bytes = try {
            activity.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        } catch (e: Exception) {
            -1L
        }
        val size = if (bytes > 0) "%.1f MB".format(bytes / 1048576f) else ""
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        try {
            activity.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth > 0) {
                val small = BitmapFactory.Options().apply { inSampleSize = (bounds.outWidth / MAX_WIDTH).coerceAtLeast(1) }
                val bitmap = activity.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, small) }
                return Info(bitmap, size, true)
            }
        } catch (e: Exception) {
            // Bukan gambar; dicoba sebagai media.
        }
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(activity, uri)
            val sec = (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) / 1000
            val frame = r.frameAtTime?.let {
                val w = minOf(it.width, MAX_WIDTH)
                Bitmap.createScaledBitmap(it, w, (w.toLong() * it.height / it.width).toInt().coerceAtLeast(1), true)
            }
            Info(frame, listOf("%d:%02d".format(sec / 60, sec % 60), size).filter { it.isNotEmpty() }.joinToString(" · "), false)
        } catch (e: Exception) {
            Info(null, size, false)
        } finally {
            r.release()
        }
    }

    /** Pratinjau bergaya kartu: media diputar otomatis, tindakan di bawahnya. */
    fun popup(activity: Activity, source: String, title: String, actions: List<Pair<String, () -> Unit>>) {
        val dialog = Dialog(activity)
        val uri = Uri.parse(source)
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(activity, 12), Ui.dp(activity, 12), Ui.dp(activity, 12), Ui.dp(activity, 12))
            setBackgroundColor(Color.rgb(18, 22, 30))
        }
        fun label(value: String) = TextView(activity).apply {
            text = value
            setTextColor(Color.WHITE)
            textSize = 15f
            minHeight = Ui.dp(activity, 48)
            gravity = Gravity.CENTER_VERTICAL
        }
        box.addView(label(title))
        val height = (activity.resources.displayMetrics.heightPixels * 0.5f).toInt()
        val media: View = if (cache.get(source)?.isImage ?: (activity.contentResolver.getType(uri)?.startsWith("image/") == true)) {
            ImageView(activity).apply { setImageURI(uri) }
        } else {
            VideoView(activity).apply {
                setVideoURI(uri)
                setOnPreparedListener { it.isLooping = true; start() }
                setOnErrorListener { _, _, _ -> box.addView(label("Media tidak bisa diputar"), 1); true }
            }
        }
        box.addView(media, LinearLayout.LayoutParams(-1, height).apply { gravity = Gravity.CENTER })
        actions.forEach { (name, run) -> box.addView(label(name).apply { setOnClickListener { dialog.dismiss(); run() } }) }
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        dialog.setContentView(box)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.setOnDismissListener { (media as? VideoView)?.stopPlayback() }
        dialog.show()
        dialog.window?.setLayout((activity.resources.displayMetrics.widthPixels * 0.92f).toInt(), -2)
    }
}
