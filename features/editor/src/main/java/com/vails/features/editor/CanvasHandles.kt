package com.vails.features.editor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View

/** Kotak konten di dalam kanvas, sama dengan ImageView FIT_CENTER. */
object CanvasFit {
    data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float)

    fun bounds(contentW: Int, contentH: Int, viewW: Int, viewH: Int): Box? {
        if (contentW <= 0 || contentH <= 0 || viewW <= 0 || viewH <= 0) return null
        val scale = minOf(viewW.toFloat() / contentW, viewH.toFloat() / contentH)
        val w = contentW * scale
        val h = contentH * scale
        val x = (viewW - w) / 2f
        val y = (viewH - h) / 2f
        return Box(x, y, x + w, y + h)
    }
}

/** Penanda sudut di sekeliling gambar. Hanya visual: tidak menangkap sentuhan, tidak mengubah crop. */
class CanvasHandles(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 3 * d
        setShadowLayer(2 * d, 0f, 0f, Color.BLACK)
    }
    private var contentW = 0
    private var contentH = 0

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    fun show(width: Int, height: Int) {
        contentW = width
        contentH = height
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val box = CanvasFit.bounds(contentW, contentH, width, height) ?: return
        val len = 16 * d
        val inset = 2 * d
        for ((x, dx) in listOf(box.left + inset to len, box.right - inset to -len)) {
            for ((y, dy) in listOf(box.top + inset to len, box.bottom - inset to -len)) {
                canvas.drawLine(x, y, x + dx, y, paint)
                canvas.drawLine(x, y, x, y + dy, paint)
            }
        }
    }
}
