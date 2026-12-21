package com.vails.core.ui

import android.app.Activity
import android.app.Dialog
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.vails.core.theme.ThemeManager

/** Bottom sheet sederhana bertema, tanpa dependensi tambahan. */
class VailsSheet(private val activity: Activity, title: String) {
    private val dialog = Dialog(activity)
    val body = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        val p = Ui.dp(activity, 20)
        setPadding(p, p, p, p)
    }

    init {
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        text(title, 18f)
    }

    fun text(value: String, size: Float = 14f): TextView = TextView(activity).apply {
        text = Redaction.mask(activity, value)
        textSize = size
        setTextColor(ThemeManager.current.colors.onBackground)
        setPadding(0, 0, 0, Ui.dp(activity, 12))
        body.addView(this)
    }

    fun add(view: View) = body.addView(view)

    fun button(label: String, close: Boolean = true, onClick: () -> Unit): TextView = text(label, 15f).apply {
        setTextColor(ThemeManager.current.colors.accent)
        gravity = Gravity.CENTER_VERTICAL
        minHeight = Ui.dp(activity, 48)
        setPadding(0, 0, 0, 0)
        setOnClickListener {
            if (close) dialog.dismiss()
            onClick()
        }
    }

    fun dismiss() = dialog.dismiss()

    fun show() {
        dialog.setContentView(ScrollView(activity).apply {
            setBackgroundColor(ThemeManager.current.colors.surface)
            addView(body)
        })
        dialog.show()
        VailsToast.overlayOn(dialog.window?.decorView as? ViewGroup)
        dialog.setOnDismissListener { VailsToast.overlayOn(null) }
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(ThemeManager.current.colors.surface))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
    }
}
