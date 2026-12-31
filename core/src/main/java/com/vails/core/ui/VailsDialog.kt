package com.vails.core.ui

import android.app.Dialog
import android.content.Context
import android.content.DialogInterface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.vails.core.theme.ThemeManager

/** Bottom sheet bertema dengan API mirip builder dialog: pesan, daftar, pilihan tunggal, input, tombol. */
class VailsDialog private constructor(context: Context) : Dialog(context) {
    /** Tekan lama pada baris daftar. */
    var onItemLongClick: ((Int) -> Unit)? = null

    class Builder(private val context: Context) {
        private var title: CharSequence? = null
        private var message: CharSequence? = null
        private var view: View? = null
        private var items: Array<out CharSequence> = emptyArray()
        private var checked = -1
        private var single = false
        private var itemClick: DialogInterface.OnClickListener? = null
        private val buttons = ArrayList<Pair<String, DialogInterface.OnClickListener?>>()
        private var cancelable = true
        private var dismissListener: DialogInterface.OnDismissListener? = null

        fun setTitle(value: CharSequence?) = apply { title = value }
        fun setMessage(value: CharSequence?) = apply { message = value }
        fun setView(value: View) = apply { view = value }
        fun setCancelable(value: Boolean) = apply { cancelable = value }
        fun setOnDismissListener(l: DialogInterface.OnDismissListener) = apply { dismissListener = l }

        fun setItems(labels: Array<out CharSequence>, l: DialogInterface.OnClickListener) = apply {
            items = labels
            itemClick = l
        }

        fun setSingleChoiceItems(labels: Array<out CharSequence>, selected: Int, l: DialogInterface.OnClickListener) = apply {
            items = labels
            checked = selected
            single = true
            itemClick = l
        }

        fun setPositiveButton(label: String, l: DialogInterface.OnClickListener?) = apply { buttons += label to l }
        fun setNegativeButton(label: String, l: DialogInterface.OnClickListener?) = apply { buttons += label to l }
        fun setNeutralButton(label: String, l: DialogInterface.OnClickListener?) = apply { buttons += label to l }

        fun create(): VailsDialog {
            val dialog = VailsDialog(context)
            val colors = ThemeManager.current.colors
            val pad = Ui.dp(context, 20)
            val root = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, pad, pad, pad)
                background = GradientDrawable().apply {
                    setColor(colors.surface)
                    val r = Ui.dp(context, 22).toFloat()
                    cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                }
            }
            fun row(value: CharSequence, size: Float, color: Int): TextView = TextView(context).apply {
                text = value
                textSize = size
                setTextColor(color)
                root.addView(this)
            }
            fun tappable(t: TextView) {
                t.minHeight = Ui.dp(context, 48)
                t.gravity = Gravity.CENTER_VERTICAL
            }
            title?.let { row(Redaction.mask(context, it), 18f, colors.onBackground) }
            message?.let { row(Redaction.mask(context, it), 14f, colors.muted).setPadding(0, Ui.dp(context, 8), 0, Ui.dp(context, 8)) }
            view?.let { v ->
                (v.parent as? ViewGroup)?.removeView(v)
                root.addView(v)
                recolor(v, colors.onBackground, colors.muted)
            }
            items.forEachIndexed { i, label ->
                val mark = if (!single) "" else if (i == checked) "●  " else "○  "
                val t = row(mark + Redaction.mask(context, label), 15f, colors.onBackground)
                tappable(t)
                t.setOnClickListener {
                    if (!single) dialog.dismiss()
                    itemClick?.onClick(dialog, i)
                }
                t.setOnLongClickListener {
                    val handler = dialog.onItemLongClick ?: return@setOnLongClickListener false
                    handler(i)
                    true
                }
            }
            // Tombol berdampingan: Batal di kiri, aksi utama bergradien di kanan.
            val bar = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                isBaselineAligned = false
            }
            fun isCancel(label: String) = label == "Batal" || label == "Tutup"
            buttons.withIndex().sortedBy { if (isCancel(it.value.first)) 0 else 1 }.forEach { (which, button) ->
                val (label, l) = button
                val main = !isCancel(label)
                val t = TextView(context).apply {
                    text = label
                    textSize = 15f
                    gravity = Gravity.CENTER
                    minHeight = Ui.dp(context, 48)
                    setTextColor(if (main) colors.onPrimary else colors.onBackground)
                    background = GradientDrawable(
                        GradientDrawable.Orientation.LEFT_RIGHT,
                        if (main) intArrayOf(colors.primary, colors.accent) else intArrayOf(colors.surfaceHigh, colors.surfaceHigh),
                    ).apply { cornerRadius = Ui.dp(context, 14).toFloat() }
                    setOnClickListener {
                        dialog.dismiss()
                        l?.onClick(dialog, which)
                    }
                }
                bar.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                    marginStart = Ui.dp(context, 4)
                    marginEnd = Ui.dp(context, 4)
                    topMargin = Ui.dp(context, 12)
                })
            }
            if (buttons.isNotEmpty()) root.addView(bar)
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
            dialog.setContentView(ScrollView(context).apply { addView(root) })
            dialog.setCancelable(cancelable)
            dialog.setOnDismissListener {
                VailsToast.overlayOn(null)
                dismissListener?.onDismiss(it)
            }
            return dialog
        }

        fun show(): VailsDialog = create().also { it.show() }

        /** Isi kustom ikut warna tema sheet, bukan tema sistem. */
        private fun recolor(v: View, text: Int, hint: Int) {
            if (v is TextView) {
                v.setTextColor(text)
                v.setHintTextColor(hint)
            }
            if (v is ViewGroup && v !is android.widget.AdapterView<*>) {
                for (i in 0 until v.childCount) recolor(v.getChildAt(i), text, hint)
            }
        }
    }

    override fun show() {
        super.show()
        window?.apply {
            setBackgroundDrawable(ColorDrawable(0))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE) // sheet naik di atas keyboard
            VailsToast.overlayOn(decorView as? ViewGroup)
        }
    }
}
