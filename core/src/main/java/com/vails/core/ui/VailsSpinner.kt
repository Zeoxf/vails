package com.vails.core.ui

import android.content.Context
import android.widget.Spinner

/** Spinner yang pilihannya tampil di sheet Vails, bukan popup bawaan sistem. */
class VailsSpinner(context: Context) : Spinner(context) {
    override fun performClick(): Boolean {
        val source = adapter ?: return true
        val labels = Array<CharSequence>(source.count) { source.getItem(it).toString() }
        VailsDialog.Builder(context)
            .setSingleChoiceItems(labels, selectedItemPosition) { dialog, index ->
                setSelection(index)
                dialog.dismiss()
            }
            .show()
        return true
    }
}
