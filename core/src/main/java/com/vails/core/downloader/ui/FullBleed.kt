package com.vails.core.downloader.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import com.vails.core.ui.Ui

/**
 * Tabel selebar layar. Isi di tengah tetap tajam; di strip kiri dan kanan, tepi isi diambil,
 * diperkecil (blur), diregangkan ke luar, lalu dipudarkan dengan mask alpha.
 */
object FullBleed {
    fun apply(view: View) {
        val strip = Ui.dp(view.context, 20)
        val edges = Edges(view, strip)
        view.foreground = edges
        val preDraw = ViewTreeObserver.OnPreDrawListener {
            keepInset(view, strip)
            widen(view)
            edges.refresh()
            true
        }
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = v.viewTreeObserver.addOnPreDrawListener(preDraw)
            override fun onViewDetachedFromWindow(v: View) = v.viewTreeObserver.removeOnPreDrawListener(preDraw)
        })
        if (view.isAttachedToWindow) view.viewTreeObserver.addOnPreDrawListener(preDraw)
    }

    /** Latar tema dipasang ulang tiap render: geser ke area tengah dan buang garis tepinya. */
    private fun keepInset(view: View, strip: Int) {
        val bg = view.background
        if (bg != null && bg !is InsetDrawable) {
            (bg.mutate() as? GradientDrawable)?.apply { setStroke(0, 0); cornerRadius = 0f }
            view.background = InsetDrawable(bg, strip, 0, strip, 0)
        }
        if (view.paddingLeft != strip || view.paddingRight != strip) view.setPadding(strip, 0, strip, 0)
    }

    private fun widen(view: View) {
        val at = IntArray(2)
        view.getLocationInWindow(at)
        val params = view.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        if (view.width == 0 || at[0] <= 0 || at[0] > Ui.dp(view.context, 32)) return
        var parent = view.parent
        while (parent is ViewGroup) {
            parent.clipChildren = false
            parent.clipToPadding = false
            parent = parent.parent
        }
        params.leftMargin -= at[0]
        params.rightMargin -= at[0]
        view.post { view.layoutParams = params }
    }

    private class Edges(private val view: View, private val strip: Int) : Drawable() {
        private var left: Bitmap? = null
        private var right: Bitmap? = null
        private var capturing = false
        private var last = 0L
        private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
        private val mask = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }

        /** Hasil di-cache; diambil ulang paling sering tiap 400 ms dan hanya saat isi berubah. */
        fun refresh() {
            val now = SystemClock.uptimeMillis()
            if (now - last < 400 || view.width <= strip * 2 || view.height == 0) return
            if (left != null && !view.isDirty) return
            last = now
            val band = Ui.dp(view.context, 56).coerceAtMost(view.width - strip * 2)
            val a = capture(strip, band) ?: return
            val b = capture(view.width - strip - band, band) ?: return
            val changed = left?.sameAs(a) != true || right?.sameAs(b) != true
            left = a
            right = b
            if (changed) view.invalidate()
        }

        private fun capture(from: Int, band: Int): Bitmap? = try {
            val w = 3
            val h = (view.height / 16).coerceIn(1, 512)
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.scale(w.toFloat() / band, h.toFloat() / view.height)
            canvas.translate(-from.toFloat(), 0f)
            capturing = true
            view.draw(canvas)
            bitmap
        } catch (e: Exception) {
            null
        } finally {
            capturing = false
        }

        override fun draw(canvas: Canvas) {
            if (capturing) return
            val w = bounds.width()
            val h = bounds.height()
            side(canvas, left ?: return, Rect(0, 0, strip, h), 0f, strip.toFloat())
            side(canvas, right ?: return, Rect(w - strip, 0, w, h), w.toFloat(), (w - strip).toFloat())
        }

        /** Alpha 0 di tepi layar ([outer]) sampai penuh di batas isi ([inner]). */
        private fun side(canvas: Canvas, source: Bitmap, area: Rect, outer: Float, inner: Float) {
            val layer = canvas.saveLayer(
                area.left.toFloat(), area.top.toFloat(), area.right.toFloat(), area.bottom.toFloat(), null
            )
            canvas.drawBitmap(source, null, area, smooth)
            mask.shader = LinearGradient(outer, 0f, inner, 0f, 0, -0x1000000, Shader.TileMode.CLAMP)
            canvas.drawRect(area, mask)
            canvas.restoreToCount(layer)
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}

        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
