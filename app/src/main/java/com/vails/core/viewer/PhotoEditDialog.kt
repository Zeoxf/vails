package com.vails.core.viewer

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.vails.contract.AssetKind
import com.vails.contract.MediaAsset
import com.vails.contract.VailsFiles
import com.vails.core.library.AssetRecord
import com.vails.core.library.Library
import com.vails.core.theme.ThemeManager
import com.vails.core.ui.Severity
import com.vails.core.ui.Ui
import com.vails.core.ui.VailsToast
import java.io.File
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

/** Sensor area (blok hitam / mosaik) dan pipet warna. Hasil selalu disimpan sebagai salinan PNG baru. */
class PhotoEditDialog(
    private val activity: Activity,
    private val source: Bitmap,
    private val title: String,
    private val onSaved: (MediaAsset) -> Unit,
) {
    private enum class Mode { BLOCK, MOSAIC, COLOR }
    private class Mark(val area: Rect, val mode: Mode)

    private var mode = Mode.BLOCK
    private val marks = ArrayList<Mark>()

    fun show() {
        val colors = ThemeManager.current.colors
        val dialog = Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val canvasView = EditView(activity)
        val status = TextView(activity).apply {
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            text = "Seret untuk menutup area"
            minHeight = Ui.dp(activity, 48)
        }
        canvasView.onColor = { pixel ->
            val hex = String.format("#%06X", pixel and 0xFFFFFF)
            status.text = "$hex  (disalin)"
            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Warna", hex))
        }
        val tools = LinearLayout(activity)
        fun tool(label: String, onClick: () -> Unit) {
            tools.addView(TextView(activity).apply {
                text = label
                setTextColor(colors.accent)
                gravity = Gravity.CENTER
                minHeight = Ui.dp(activity, 56)
                val p = Ui.dp(activity, 14)
                setPadding(p, 0, p, 0)
                setOnClickListener { onClick() }
            })
        }
        fun pick(next: Mode, hint: String) {
            mode = next
            status.text = hint
        }
        tool("Blok hitam") { pick(Mode.BLOCK, "Seret untuk menutup area") }
        tool("Mosaik") { pick(Mode.MOSAIC, "Seret untuk mosaik (teks kecil: pakai Blok hitam)") }
        tool("Pipet") { pick(Mode.COLOR, "Ketuk foto untuk mengambil warna") }
        tool("Urungkan") {
            marks.removeLastOrNull()
            canvasView.invalidate()
        }
        tool("Simpan salinan") {
            if (marks.isEmpty()) {
                VailsToast.show(activity, "Belum ada area yang ditutup")
            } else {
                dialog.dismiss()
                save()
            }
        }
        tool("Tutup") { dialog.dismiss() }
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            fitsSystemWindows = true
            addView(status)
            addView(canvasView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(HorizontalScrollView(activity).apply { addView(tools) })
        }
        dialog.setContentView(root)
        dialog.show()
    }

    private fun <T> MutableList<T>.removeLastOrNull(): T? = if (isEmpty()) null else removeAt(lastIndex)

    private fun draw(canvas: Canvas, mark: Mark) {
        if (mark.mode == Mode.BLOCK) {
            canvas.drawRect(mark.area, Paint().apply { color = Color.BLACK })
            return
        }
        val a = mark.area
        val cell = max(1, max(a.width(), a.height()) / 8)
        val part = Bitmap.createBitmap(source, a.left, a.top, a.width(), a.height())
        val tiny = Bitmap.createScaledBitmap(part, max(1, a.width() / cell), max(1, a.height() / cell), true)
        canvas.drawBitmap(tiny, null, a, Paint().apply { isFilterBitmap = false })
    }

    private fun save() {
        Thread {
            var error: String? = null
            var asset: MediaAsset? = null
            try {
                val out = source.copy(Bitmap.Config.ARGB_8888, true)
                val canvas = Canvas(out)
                marks.forEach { draw(canvas, it) }
                val id = "edit-" + UUID.randomUUID().toString().take(8)
                val name = "vails-$id.png"
                val uri = if (Build.VERSION.SDK_INT >= 29) {
                    val resolver = activity.contentResolver
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                        put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
                        put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/Vails")
                    }
                    val target = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("MediaStore menolak")
                    try {
                        resolver.openOutputStream(target)?.use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
                            ?: error("Tidak bisa menulis")
                    } catch (e: Exception) {
                        resolver.delete(target, null, null)
                        throw e
                    }
                    target.toString()
                } else {
                    val dir = activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: error("Penyimpanan tidak tersedia")
                    val file = File(dir, name)
                    file.outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    VailsFiles.uriFor(activity, file).toString()
                }
                asset = MediaAsset(
                    id = id,
                    uri = uri,
                    mimeType = "image/png",
                    kind = AssetKind.PHOTO,
                    title = "$title (sensor)",
                    capturedAt = System.currentTimeMillis(),
                )
                Library.index.put(AssetRecord(asset = asset))
            } catch (e: Exception) {
                error = e.message ?: "tidak diketahui"
            }
            activity.runOnUiThread {
                val saved = asset
                if (error != null || saved == null) {
                    VailsToast.show(activity, "Gagal menyimpan: $error", Severity.DANGER)
                } else if (!activity.isDestroyed) {
                    VailsToast.show(activity, "Salinan tersimpan", Severity.SUCCESS)
                    onSaved(saved)
                }
            }
        }.start()
    }

    private inner class EditView(context: Context) : View(context) {
        var onColor: ((Int) -> Unit)? = null
        private val shown = RectF()
        private var startX = 0f
        private var startY = 0f
        private var drag: RectF? = null
        private val outline = Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = 4f
            color = Color.WHITE
        }

        override fun onDraw(canvas: Canvas) {
            val s = min(width / source.width.toFloat(), height / source.height.toFloat())
            val w = source.width * s
            val h = source.height * s
            shown.set((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
            canvas.drawBitmap(source, null, shown, null)
            canvas.save()
            canvas.translate(shown.left, shown.top)
            canvas.scale(s, s)
            marks.forEach { draw(canvas, it) }
            canvas.restore()
            drag?.let { canvas.drawRect(it, outline) }
        }

        private fun px(x: Float) = ((x - shown.left) / shown.width() * source.width).toInt().coerceIn(0, source.width)
        private fun py(y: Float) = ((y - shown.top) / shown.height() * source.height).toInt().coerceIn(0, source.height)

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (shown.isEmpty) return false
            if (mode == Mode.COLOR) {
                if (event.actionMasked == MotionEvent.ACTION_UP && shown.contains(event.x, event.y)) {
                    onColor?.invoke(source.getPixel(min(px(event.x), source.width - 1), min(py(event.y), source.height - 1)))
                }
                return true
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.x
                    startY = event.y
                }
                MotionEvent.ACTION_MOVE ->
                    drag = RectF(min(startX, event.x), min(startY, event.y), max(startX, event.x), max(startY, event.y))
                MotionEvent.ACTION_UP -> {
                    drag?.let {
                        val area = Rect(px(it.left), py(it.top), px(it.right), py(it.bottom))
                        if (area.width() > 1 && area.height() > 1) marks += Mark(area, mode)
                    }
                    drag = null
                }
                MotionEvent.ACTION_CANCEL -> drag = null
            }
            invalidate()
            return true
        }
    }
}
