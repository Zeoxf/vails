package com.vails.core.downloader.ui

import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.drawable.shapes.RectShape
import android.graphics.drawable.ShapeDrawable
import android.view.View
import android.view.ViewGroup
import com.vails.core.ui.Ui

/** Wadah selebar layar dengan tepi kiri (cyan) dan kanan (ungu) yang memudar; bagian tengah tetap tajam. */
object FullBleed {
    fun apply(view: View) {
        val edge = Ui.dp(view.context, 24).toFloat()
        view.foreground = ShapeDrawable(RectShape()).apply {
            shaderFactory = object : ShapeDrawable.ShaderFactory() {
                override fun resize(width: Int, height: Int): Shader {
                    val f = (edge / width.coerceAtLeast(1)).coerceAtMost(0.2f)
                    return LinearGradient(
                        0f, 0f, width.toFloat(), 0f,
                        intArrayOf(0x8022D3EE.toInt(), 0x300B1020, 0, 0, 0x300B1020, 0x807C3AED.toInt()),
                        floatArrayOf(0f, f / 2, f, 1f - f, 1f - f / 2, 1f),
                        Shader.TileMode.CLAMP,
                    )
                }
            }
        }
        // Melebar hingga tepi layar sebesar jarak wadah dari sisi kiri.
        view.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            val at = IntArray(2)
            v.getLocationInWindow(at)
            val params = v.layoutParams as? ViewGroup.MarginLayoutParams ?: return@addOnLayoutChangeListener
            if (v.width > 0 && at[0] > 0 && at[0] <= Ui.dp(v.context, 32)) {
                var parent = v.parent
                while (parent is ViewGroup) {
                    parent.clipChildren = false
                    parent.clipToPadding = false
                    parent = parent.parent
                }
                params.leftMargin -= at[0]
                params.rightMargin -= at[0]
                v.post { v.layoutParams = params }
            }
        }
    }
}
