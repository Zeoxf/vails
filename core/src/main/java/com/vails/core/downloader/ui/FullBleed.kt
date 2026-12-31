package com.vails.core.downloader.ui

import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import com.vails.core.ui.Ui

/** Tabel selebar layar; isi diberi inset kiri-kanan. Tanpa efek blur di tepi. */
object FullBleed {
    fun apply(view: View) {
        val strip = Ui.dp(view.context, 20)
        val preDraw = ViewTreeObserver.OnPreDrawListener {
            keepInset(view, strip)
            widen(view)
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
}
