package com.vails.features.editor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import org.json.JSONArray
import org.json.JSONObject

/** Satu layer Studio. Waktu dihitung dari awal hasil; endMs 0 = sampai selesai. */
data class Layer(
    val id: Long, val isText: Boolean, val value: String, val color: Int = -1,
    val size: Float = .3f, val x: Float = .5f, val y: Float = .5f, val opacity: Float = 1f,
    val hidden: Boolean = false, val locked: Boolean = false, val startMs: Long = 0, val endMs: Long = 0,
) {
    fun visibleAt(ms: Long) = !hidden && ms >= startMs && (endMs <= 0 || ms < endMs)
}

object LayerStack {
    const val MAX = 8

    /** Layer yang sedang diatur di Studio. */
    var selected = 0L

    fun encode(list: List<Layer>) = JSONArray().also { a ->
        list.forEach {
            a.put(JSONObject().put("id", it.id).put("text", it.isText).put("value", it.value).put("color", it.color)
                .put("size", it.size.toDouble()).put("x", it.x.toDouble()).put("y", it.y.toDouble())
                .put("opacity", it.opacity.toDouble()).put("hidden", it.hidden).put("locked", it.locked)
                .put("start", it.startMs).put("end", it.endMs))
        }
    }

    fun decode(a: JSONArray?): List<Layer> = if (a == null) emptyList() else List(minOf(a.length(), MAX)) { i ->
        val o = a.getJSONObject(i)
        Layer(o.getLong("id"), o.getBoolean("text"), o.getString("value"), o.getInt("color"),
            o.getDouble("size").toFloat(), o.getDouble("x").toFloat(), o.getDouble("y").toFloat(),
            o.getDouble("opacity").toFloat(), o.getBoolean("hidden"), o.getBoolean("locked"),
            o.getLong("start"), o.getLong("end"))
    }

    /** Bitmap layer (opasitas sudah menyatu) dan lebarnya relatif terhadap bingkai. */
    fun bitmap(context: android.content.Context, layer: Layer): Pair<Bitmap, Float>? = runCatching {
        val base: Bitmap
        val fraction: Float
        if (layer.isText) {
            // Ukuran teks ikut slider Ukuran: 30% setara ukuran teks normal.
            base = TextLayer.bitmap(EditState(text = layer.value, textColor = layer.color, textSize = .08f))
            fraction = TextLayer.fraction(base) * layer.size / .3f
        } else {
            fun read(o: BitmapFactory.Options) =
                context.contentResolver.openInputStream(Uri.parse(layer.value)).use { BitmapFactory.decodeStream(it, null, o) }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            read(bounds)
            base = requireNotNull(read(BitmapFactory.Options().apply {
                inSampleSize = (maxOf(bounds.outWidth, bounds.outHeight) / 1080).coerceAtLeast(1)
            }))
            fraction = layer.size
        }
        val out = if (layer.opacity >= 1f) base else {
            val faded = Bitmap.createBitmap(base.width, base.height, Bitmap.Config.ARGB_8888)
            Canvas(faded).drawBitmap(base, 0f, 0f, Paint().apply { alpha = (layer.opacity * 255).toInt() })
            faded
        }
        out to fraction
    }.getOrNull()

    fun draw(context: android.content.Context, target: Bitmap, layers: List<Layer>) {
        layers.filter { !it.hidden }.forEach { layer ->
            val (art, fraction) = bitmap(context, layer) ?: return@forEach
            val w = target.width * fraction
            val h = w * art.height / art.width
            val left = target.width * layer.x - w / 2
            val top = target.height * layer.y - h / 2
            Canvas(target).drawBitmap(art, null, android.graphics.RectF(left, top, left + w, top + h), Paint(Paint.FILTER_BITMAP_FLAG))
        }
    }
}

/** Menampilkan layer di atas preview, mengikuti waktu putar; layer terbuka kunci bisa digeser. */
class LayerViews(
    private val box: FrameLayout,
    /** Layer diletakkan tepat di atas view ini, di bawah tombol kontrol. */
    private val anchor: View,
    private val frame: () -> android.graphics.RectF,
    private val time: () -> Long,
    private val moved: (Layer) -> Unit,
) {
    private var shown: List<Triple<Layer, ImageView, Float>> = emptyList()
    private var layers: List<Layer> = emptyList()
    private var dragging = false
    private val tick = object : Runnable {
        override fun run() {
            place()
            if (shown.isNotEmpty()) box.postDelayed(this, 100)
        }
    }

    fun show(next: List<Layer>) {
        if (next != layers) {
            layers = next
            shown.forEach { box.removeView(it.second) }
            var at = box.indexOfChild(anchor) + 1
            shown = next.mapNotNull { layer ->
                val (art, fraction) = LayerStack.bitmap(box.context, layer) ?: return@mapNotNull null
                val view = ImageView(box.context).apply { scaleType = ImageView.ScaleType.FIT_XY; setImageBitmap(art) }
                box.addView(view, at++, FrameLayout.LayoutParams(0, 0))
                if (!layer.locked) drag(view, layer)
                Triple(layer, view, fraction)
            }
        }
        box.removeCallbacks(tick)
        box.post(tick)
    }

    private fun place() {
        if (dragging) return
        val area = frame()
        shown.forEach { (layer, view, fraction) ->
            view.visibility = if (area.width() > 0 && layer.visibleAt(time())) View.VISIBLE else View.GONE
            val art = view.drawable ?: return@forEach
            val w = (area.width() * fraction).toInt()
            val h = w * art.intrinsicHeight / art.intrinsicWidth.coerceAtLeast(1)
            val params = view.layoutParams
            if (params.width != w || params.height != h) { params.width = w; params.height = h; view.layoutParams = params }
            view.translationX = area.left + area.width() * layer.x - w / 2f
            view.translationY = area.top + area.height() * layer.y - h / 2f
        }
    }

    private fun drag(view: ImageView, layer: Layer) {
        var dx = 0f
        var dy = 0f
        view.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragging = true
                    dx = v.x - e.rawX; dy = v.y - e.rawY
                    v.parent.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_MOVE -> { v.x = e.rawX + dx; v.y = e.rawY + dy }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    val area = frame()
                    if (area.width() > 0 && area.height() > 0) moved(layer.copy(
                        x = ((v.x + v.width / 2f - area.left) / area.width()).coerceIn(0f, 1f),
                        y = ((v.y + v.height / 2f - area.top) / area.height()).coerceIn(0f, 1f)))
                }
            }
            true
        }
    }
}
