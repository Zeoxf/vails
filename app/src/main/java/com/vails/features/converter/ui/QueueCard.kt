package com.vails.features.converter.ui

import android.content.Context
import android.graphics.Bitmap
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.vails.core.theme.ThemeManager
import com.vails.core.ui.Tokens
import com.vails.core.ui.Ui
import com.vails.core.ui.UiState
import com.vails.core.ui.applyState
import com.vails.features.converter.exec.JobState

/** Tampilan satu status pekerjaan; murni agar bisa diuji. */
data class QueueStatus(val label: String, val ui: UiState, val busy: Boolean = false, val retry: Boolean = false) {
    companion object {
        fun of(state: JobState) = when (state) {
            JobState.QUEUED -> QueueStatus("Antre", UiState.NORMAL)
            JobState.PROBING -> QueueStatus("Memeriksa", UiState.LOADING, busy = true)
            JobState.RUNNING -> QueueStatus("Diproses", UiState.LOADING, busy = true)
            JobState.PAUSED -> QueueStatus("Dijeda", UiState.NORMAL)
            JobState.VERIFYING -> QueueStatus("Memverifikasi", UiState.LOADING, busy = true)
            JobState.COMMITTING -> QueueStatus("Menyimpan", UiState.LOADING, busy = true)
            JobState.DONE -> QueueStatus("Selesai", UiState.ACTIVE)
            JobState.FAILED -> QueueStatus("Gagal", UiState.ERROR, retry = true)
            JobState.CANCELLED -> QueueStatus("Dibatalkan", UiState.NORMAL, retry = true)
        }
    }
}

/** Kartu antrean/hasil: gambar kecil, nama, format, status, progres, galat, ulangi, hapus. */
class QueueCard(context: Context) : LinearLayout(context) {
    private fun dp(v: Int) = Ui.dp(context, v)
    private fun text(size: Float) = TextView(context).apply { textSize = size }
    private fun button(label: String) = text(Tokens.TEXT_CAPTION).apply {
        text = label
        gravity = Gravity.CENTER
        minHeight = dp(Tokens.TOUCH)
        minWidth = dp(88)
    }

    private val picture = ImageView(context)
    private val name = text(Tokens.TEXT_LABEL).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }
    private val formats = text(Tokens.TEXT_CAPTION)
    private val state = text(Tokens.TEXT_CAPTION).apply { setPadding(dp(Tokens.SPACE_M), dp(Tokens.SPACE_XS), dp(Tokens.SPACE_M), dp(Tokens.SPACE_XS)) }
    private val bar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
    private val error = text(Tokens.TEXT_CAPTION)
    private val retry = button("Ulangi")
    private val remove = button("Hapus")
    private val actions = LinearLayout(context).apply { gravity = Gravity.END }

    init {
        orientation = VERTICAL
        // Tombol tidak boleh mengambil fokus agar ketukan baris ListView tetap jalan.
        descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        setPadding(dp(Tokens.SPACE_M), dp(Tokens.SPACE_M), dp(Tokens.SPACE_M), dp(Tokens.SPACE_M))
        val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(picture, LayoutParams(dp(Tokens.TOUCH), dp(Tokens.TOUCH)).apply { marginEnd = dp(Tokens.SPACE_M) })
        val words = LinearLayout(context).apply { orientation = VERTICAL }
        words.addView(name)
        words.addView(formats)
        top.addView(words, LayoutParams(0, -2, 1f))
        top.addView(state)
        addView(top)
        addView(bar, LayoutParams(-1, dp(Tokens.SPACE_S)).apply { topMargin = dp(Tokens.SPACE_S) })
        addView(error)
        listOf(retry, remove).forEach { actions.addView(it, LayoutParams(-2, -2).apply { marginStart = dp(Tokens.SPACE_S) }) }
        addView(actions)
    }

    fun bind(
        title: String, format: String, status: QueueStatus, detail: String, thumb: Bitmap?, icon: Int,
        onRetry: (() -> Unit)?, onRemove: (() -> Unit)?,
    ) {
        val c = ThemeManager.current.colors
        if (thumb != null) { picture.imageTintList = null; picture.setImageBitmap(thumb) }
        else { picture.imageTintList = android.content.res.ColorStateList.valueOf(c.primary); picture.setImageResource(icon) }
        name.text = title; name.setTextColor(c.onBackground)
        formats.text = format; formats.setTextColor(c.muted)
        state.text = status.label; state.applyState(status.ui)
        bar.visibility = if (status.busy || status.ui == UiState.ACTIVE) View.VISIBLE else View.GONE
        bar.isIndeterminate = status.busy
        if (!status.busy) bar.progress = 100
        error.text = detail; error.setTextColor(if (status.ui == UiState.ERROR) c.bad else c.muted)
        error.visibility = if (detail.isEmpty()) View.GONE else View.VISIBLE
        listOf(retry to onRetry.takeIf { status.retry }, remove to onRemove).forEach { (view, click) ->
            view.visibility = if (click == null) View.GONE else View.VISIBLE
            view.applyState(UiState.NORMAL)
            view.setOnClickListener { click?.invoke() }
        }
        actions.visibility = if (onRemove == null && !(status.retry && onRetry != null)) View.GONE else View.VISIBLE
    }
}
