package com.vails.features.editor

import android.animation.ValueAnimator
import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import com.vails.contract.ExportProgress
import com.vails.contract.MediaAsset
import com.vails.core.R
import com.vails.core.theme.ThemeManager

interface ExportListener {
    fun started(totalMs: Long)
    fun finished(asset: MediaAsset?)
    fun failed(message: String)
}

/** Lapisan ekspor: animasi logo dengan cincin persen, lalu pemutar hasil. */
class ExportOverlay(private val activity: Activity, private val container: ViewGroup) : ExportListener {
    private var layer: LinearLayout? = null

    private fun dp(v: Int) = (v * activity.resources.displayMetrics.density).toInt()

    private fun open(): LinearLayout {
        close()
        return LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(ThemeManager.current.colors.background)
            isClickable = true
            elevation = dp(32).toFloat()
            container.addView(this, ViewGroup.LayoutParams(-1, -1))
            layer = this
        }
    }

    private fun close() {
        layer?.let { container.removeView(it) }
        layer = null
    }

    private fun label(value: String) = TextView(activity).apply {
        text = value; textSize = 16f; setTextColor(ThemeManager.current.colors.onBackground); gravity = Gravity.CENTER
        minHeight = dp(52); setPadding(dp(16), dp(8), dp(16), dp(8))
    }

    override fun started(totalMs: Long) {
        val view = open()
        view.addView(ProgressLogo(activity, totalMs), LinearLayout.LayoutParams(dp(260), dp(300)))
        view.addView(label(if (GpuExport.note.isEmpty()) "Mengekspor…" else "Mengekspor…\n" + GpuExport.note))
    }

    override fun failed(message: String) {
        val view = open()
        view.addView(label(message))
        view.addView(label("Tutup").apply { setOnClickListener { close() } })
    }

    override fun finished(asset: MediaAsset?) {
        if (asset == null) return close()
        val view = open()
        val uri = Uri.parse(asset.uri)
        val stage = FrameLayout(activity)
        if (asset.mimeType.startsWith("image/")) {
            stage.addView(ImageView(activity).apply { setImageURI(uri) }, FrameLayout.LayoutParams(-1, -1))
        } else {
            val video = VideoView(activity).apply { setZOrderMediaOverlay(true) } // di atas surface editor
            stage.addView(video, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
            video.setMediaController(MediaController(activity).also { it.setAnchorView(stage) })
            video.setOnPreparedListener { video.start() }
            video.setVideoURI(uri)
        }
        view.addView(stage, LinearLayout.LayoutParams(-1, 0, 4f))
        val bar = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        bar.addView(label("Tutup").apply { setOnClickListener { close() } })
        bar.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
        bar.addView(label("Bagikan").apply { setOnClickListener { share(uri, asset) } })
        view.addView(bar, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    private fun share(uri: Uri, asset: MediaAsset) {
        val send = Intent(Intent.ACTION_SEND).setType(asset.mimeType).putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(asset.title, uri)
        runCatching { activity.startActivity(Intent.createChooser(send, asset.title)) }
    }

    private class ProgressLogo(activity: Activity, private val totalMs: Long) : View(activity) {
        private val logo = activity.getDrawable(R.drawable.ic_vails_signature)!!.mutate().apply { setTint(ThemeManager.current.colors.onBackground) }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val path = Path()
        private var phase = 0f
        private val startedAt = android.os.SystemClock.uptimeMillis()
        private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1600
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { phase = it.animatedValue as Float; invalidate() }
        }

        override fun onAttachedToWindow() { super.onAttachedToWindow(); animator.start() }
        override fun onDetachedFromWindow() { animator.cancel(); super.onDetachedFromWindow() }

        override fun onDraw(c: Canvas) {
            val cx = width / 2f
            val cy = width / 2f
            val d = resources.displayMetrics.density
            val radius = width / 2f - 8 * d
            // Tanpa laporan dari mesin (foto, potong, audio) cincin hanya berputar, tanpa angka palsu.
            val percent = ExportProgress.percent(totalMs, ProjectCanvas.active?.fps ?: 30)

            paint.strokeWidth = 6 * d
            paint.color = ThemeManager.current.colors.outline
            c.drawCircle(cx, cy, radius, paint)
            paint.color = ThemeManager.current.colors.primary
            val start = if (percent < 0) phase * 360f - 90f else -90f
            val sweep = if (percent < 0) 80f else percent * 3.6f
            c.drawArc(cx - radius, cy - radius, cx + radius, cy + radius, start, sweep, false, paint)

            // Zoom masuk-keluar.
            val scale = 1f + 0.09f * kotlin.math.sin(phase * 2 * Math.PI).toFloat()
            val w = radius * 1.25f * scale
            val h = w * 285 / 415
            logo.setBounds((cx - w / 2).toInt(), (cy - h * 0.65f).toInt(), (cx + w / 2).toInt(), (cy + h * 0.35f).toInt())
            logo.draw(c)

            // Riak pesisir di bawah logo.
            paint.strokeWidth = 2 * d
            for (i in 0..2) {
                paint.color = (ThemeManager.current.colors.accent and 0x00FFFFFF) or ((150 - i * 40) shl 24)
                val half = radius * (0.6f - i * 0.13f)
                val y = cy + radius * 0.36f + i * 9 * d
                val wave = 4 * d * kotlin.math.sin((phase + i * 0.3f) * 2 * Math.PI).toFloat()
                path.reset()
                path.moveTo(cx - half, y)
                path.quadTo(cx - half / 2, y - wave, cx, y)
                path.quadTo(cx + half / 2, y + wave, cx + half, y)
                c.drawPath(path, paint)
            }

            run {
                paint.style = Paint.Style.FILL
                paint.color = ThemeManager.current.colors.onBackground
                paint.textSize = 20 * d
                paint.textAlign = Paint.Align.CENTER
                val elapsed = (android.os.SystemClock.uptimeMillis() - startedAt) / 1000
                c.drawText(if (percent >= 0) "$percent%" else "Menyiapkan… $elapsed dtk", cx, height - 10 * d, paint)
                paint.style = Paint.Style.STROKE
            }
        }
    }
}
