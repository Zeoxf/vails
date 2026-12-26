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
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

object Filters {
    val ALL = listOf("none" to "Asli", "mono" to "Mono", "fade" to "Fade", "sepia" to "Sepia", "invert" to "Negatif")
}

/**
 * Baris thumbnail filter selebar panel (tanpa gulir). Satu bitmap kecil dipakai bersama; tiap filter hanya ColorMatrix
 * (matriks yang sama dengan preview/ekspor). Instans dipertahankan agar thumbnail tidak dibuat ulang.
 */
class FilterStrip(context: Context, onPick: (String) -> Unit) : LinearLayout(context) {
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private val side = dp(64)
    private var source: Bitmap? = null
    private val sample: Bitmap by lazy {
        Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888).also {
            Canvas(it).drawPaint(Paint().apply {
                shader = LinearGradient(0f, 0f, side.toFloat(), side.toFloat(),
                    com.vails.core.theme.ThemeManager.current.colors.let { c -> intArrayOf(c.primary, c.accent, c.warn) }, null, Shader.TileMode.CLAMP)
            })
        }
    }
    private val images = ArrayList<ImageView>()
    private val items: List<Pair<String, LinearLayout>>

    init {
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
                setPadding(dp(4), dp(4), dp(4), dp(4))
                addView(image, LayoutParams(-1, side))
                addView(TextView(context).apply {
                    text = label
                    textSize = 11f
                    gravity = Gravity.CENTER
                    tag = "vt:text"
                })
                setOnClickListener { onPick(id) }
            }
            addView(item, LayoutParams(0, -2, 1f).apply { setMargins(dp(2), dp(4), dp(2), dp(4)) })
            id to item
        }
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
