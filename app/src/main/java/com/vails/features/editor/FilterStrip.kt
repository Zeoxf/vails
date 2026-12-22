package com.vails.features.editor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.media.ThumbnailUtils
import android.view.Gravity
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

object Filters {
    val ALL = listOf("none" to "Asli", "mono" to "Mono", "fade" to "Fade", "sepia" to "Sepia", "invert" to "Negatif")
}

/**
 * Deretan thumbnail filter. Satu bitmap kecil dipakai bersama; tiap filter hanya ColorMatrix
 * (matriks yang sama dengan preview/ekspor). Instans dipertahankan sehingga posisi gulir tidak hilang.
 */
class FilterStrip(context: Context, onPick: (String) -> Unit) : HorizontalScrollView(context) {
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private val side = dp(56)
    private var source: Bitmap? = null
    private val sample: Bitmap by lazy {
        Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888).also {
            Canvas(it).drawPaint(Paint().apply {
                shader = LinearGradient(0f, 0f, side.toFloat(), side.toFloat(),
                    intArrayOf(0xFF4EE6D8.toInt(), 0xFF7C8CFF.toInt(), 0xFFF2A65A.toInt()), null, Shader.TileMode.CLAMP)
            })
        }
    }
    private val images = ArrayList<ImageView>()
    private val items: List<Pair<String, LinearLayout>>

    init {
        isHorizontalScrollBarEnabled = false
        val line = LinearLayout(context)
        items = Filters.ALL.map { (id, label) ->
            val image = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                colorFilter = ColorMatrixColorFilter(EditState(filter = id).matrix())
            }
            images.add(image)
            val item = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                tag = "vt:chip"
                contentDescription = "Filter $label"
                setPadding(dp(5), dp(5), dp(5), dp(3))
                addView(image, LinearLayout.LayoutParams(side, side))
                addView(TextView(context).apply {
                    text = label
                    textSize = 11f
                    gravity = Gravity.CENTER
                    tag = "vt:text"
                })
                setOnClickListener { onPick(id) }
            }
            line.addView(item, LinearLayout.LayoutParams(-2, -2).apply { setMargins(0, dp(4), dp(6), dp(4)) })
            id to item
        }
        addView(line)
        images.forEach { it.setImageBitmap(sample) }
    }

    fun source(bitmap: Bitmap?) {
        if (bitmap === source) return
        source = bitmap
        val thumb = bitmap?.let { ThumbnailUtils.extractThumbnail(it, side, side) } ?: sample
        images.forEach { it.setImageBitmap(thumb) }
    }

    fun select(filter: String) = items.forEach { (id, view) -> view.isSelected = id == filter }
}
