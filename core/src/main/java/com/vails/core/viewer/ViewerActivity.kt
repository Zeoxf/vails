package com.vails.core.viewer

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import com.vails.core.provider.VailsFiles
import com.vails.core.ui.Ui
import java.util.concurrent.Executors

/** Viewer dasar: foto, musik, video. (Album/tag: rencana.) */
class ViewerActivity : Activity() {

    private lateinit var info: TextView
    private lateinit var content: FrameLayout
    private var videoView: VideoView? = null
    private val worker = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Viewer"

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = Ui.dp(this@ViewerActivity, 8)
            setPadding(p, p, p, p)
        }
        val bar = Ui.row(this).apply {
            addView(Ui.button(this@ViewerActivity, "Pilih berkas") { pickFile() })
            addView(Ui.button(this@ViewerActivity, "Unduhan") { showDownloads() })
        }
        root.addView(bar)
        info = Ui.body(this, "Pilih foto, musik, atau video.")
        root.addView(info)
        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        intent?.data?.let { show(it) }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PICK && resultCode == RESULT_OK) {
            data?.data?.let { show(it) }
        }
    }

    override fun onPause() {
        videoView?.pause()
        super.onPause()
    }

    override fun onDestroy() {
        videoView?.stopPlayback()
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun pickFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "audio/*", "video/*"))
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQ_PICK)
    }

    private fun showDownloads() {
        val files = VailsFiles.downloadsDir(this).listFiles()?.filter { it.isFile }?.sortedBy { it.name }.orEmpty()
        if (files.isEmpty()) {
            Toast.makeText(this, "Folder unduhan kosong", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Unduhan")
            .setItems(files.map { it.name }.toTypedArray()) { _, which ->
                show(VailsFiles.uriFor(this, files[which]))
            }
            .show()
    }

    private fun show(uri: Uri) {
        videoView?.stopPlayback()
        videoView = null
        content.removeAllViews()
        info.text = uri.lastPathSegment ?: uri.toString()

        when (MediaKind.detect(this, uri)) {
            MediaKind.IMAGE -> showImage(uri)
            MediaKind.AUDIO -> {
                info.text = "Memutar audio: ${info.text}"
                showPlayer(uri)
            }
            MediaKind.VIDEO -> showPlayer(uri)
            MediaKind.UNKNOWN -> info.text = "Jenis berkas tidak didukung: ${info.text}"
        }
    }

    private fun showImage(uri: Uri) {
        val metrics = resources.displayMetrics
        val maxPx = maxOf(metrics.widthPixels, metrics.heightPixels)
        worker.execute {
            val bmp = try {
                BitmapLoader.decode(this, uri, maxPx)
            } catch (e: Exception) {
                null
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (bmp == null) {
                    info.text = "Gagal membuka gambar"
                } else {
                    content.removeAllViews()
                    content.addView(ImageView(this).apply {
                        setImageBitmap(bmp)
                        scaleType = ImageView.ScaleType.FIT_CENTER
                    })
                }
            }
        }
    }

    private fun showPlayer(uri: Uri) {
        val vv = VideoView(this)
        val controller = MediaController(this)
        controller.setAnchorView(vv)
        vv.setMediaController(controller)
        vv.setOnPreparedListener { it.start() }
        vv.setOnErrorListener { _, _, _ ->
            info.text = "Gagal memutar media"
            true
        }
        vv.setVideoURI(uri)
        videoView = vv
        content.addView(vv, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT,
            Gravity.CENTER,
        ))
    }

    companion object {
        private const val REQ_PICK = 1001
    }
}
