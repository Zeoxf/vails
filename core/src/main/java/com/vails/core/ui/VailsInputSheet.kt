package com.vails.core.ui

import android.app.Activity
import android.app.Dialog
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.vails.core.theme.ThemeManager

/**
 * Form bottom sheet. Sheet TIDAK tertutup bila [show] `onSave` mengembalikan pesan galat,
 * sehingga ketikan pengguna tidak hilang. Naik di atas keyboard.
 */
class VailsInputSheet(private val activity: Activity, private val title: String) {
    data class Field(val label: String, val value: String, val maxLines: Int = 1)

    private val fields = ArrayList<Field>()

    fun field(label: String, value: String, maxLines: Int = 1) = apply { fields += Field(label, value, maxLines) }

    /** [onSave] menerima nilai sesuai urutan field; null = berhasil, selain itu pesan galat. */
    fun show(saveLabel: String = "Simpan", onSave: (List<String>) -> String?) {
        val colors = ThemeManager.current.colors
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val p = Ui.dp(activity, 20)
            setPadding(p, p, p, p)
            background = GradientDrawable().apply { setColor(colors.surface) }
        }
        fun label(value: String, size: Float, color: Int) = TextView(activity).apply {
            text = value
            textSize = size
            setTextColor(color)
            root.addView(this)
        }
        label(title, 18f, colors.onBackground)
        val inputs = fields.map { f ->
            label(f.label, 12f, colors.muted).setPadding(0, Ui.dp(activity, 12), 0, 0)
            EditText(activity).apply {
                setText(f.value)
                maxLines = f.maxLines
                setSingleLine(f.maxLines == 1)
                setTextColor(colors.onBackground)
                contentDescription = f.label
                root.addView(this)
            }
        }
        val error = label("", 13f, colors.bad)
        fun action(value: String, onClick: () -> Unit) = label(value, 15f, colors.accent).apply {
            gravity = Gravity.CENTER_VERTICAL
            minHeight = Ui.dp(activity, 48)
            setOnClickListener { onClick() }
        }
        action(saveLabel) {
            val problem = onSave(inputs.map { it.text.toString().trim() })
            if (problem == null) dialog.dismiss() else error.text = problem
        }
        action("Batal") { dialog.dismiss() }
        dialog.setContentView(ScrollView(activity).apply { addView(root) })
        dialog.setOnDismissListener { VailsToast.overlayOn(null) }
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(colors.surface))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            VailsToast.overlayOn(decorView as? ViewGroup)
        }
    }
}
