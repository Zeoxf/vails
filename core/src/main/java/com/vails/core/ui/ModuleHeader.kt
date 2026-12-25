package com.vails.core.ui

import android.app.Activity
import android.content.res.ColorStateList
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.vails.contract.EngineAvailability
import com.vails.contract.EngineStatus
import com.vails.contract.ModuleRouter
import com.vails.core.R
import com.vails.core.theme.ThemeManager
import java.io.File
import java.util.Locale

/** Ringkasan status mesin untuk header (murni, bisa diuji). */
data class EngineBadge(val state: UiState, val label: String) {
    companion object {
        fun of(status: EngineStatus, testing: Boolean = false) = when (status) {
            EngineStatus.READY -> EngineBadge(UiState.ACTIVE, "FFmpeg aktif")
            EngineStatus.INSTALLED ->
                if (testing) EngineBadge(UiState.LOADING, "Menguji FFmpeg…")
                else EngineBadge(UiState.NORMAL, "FFmpeg terpasang")
            EngineStatus.NOT_INSTALLED -> EngineBadge(UiState.NORMAL, "Perlu modul FFmpeg")
            else -> EngineBadge(UiState.ERROR, status.label)
        }
    }
}

/**
 * Header modul ringkas: ikon, judul, deskripsi, menu diagnostik, lalu status mesin dan penyimpanan.
 * Status mesin ikut diperbarui saat mesin dipasang atau dicopot.
 */
class ModuleHeader(
    private val activity: Activity,
    icon: Int,
    title: String?,
    description: String,
    private val storageDir: () -> File,
    onMenu: () -> Unit = { EngineSheet.show(activity) },
) : LinearLayout(activity) {
    private val status: TextView
    private var badge = EngineBadge.of(EngineStatus.NOT_INSTALLED)
    private var extra: String? = null
    private val engineChanged: () -> Unit = { refreshEngine() }

    init {
        val t = ThemeManager.current
        val c = t.colors
        fun dp(v: Int) = Ui.dp(context, v)
        fun text(value: String, size: Float, color: Int) =
            TextView(context).apply { text = value; textSize = size; setTextColor(color) }
        orientation = VERTICAL
        background = t.card(Tokens.RADIUS_CARD.toFloat())
        setPadding(dp(Tokens.SPACE_M), dp(Tokens.SPACE_M), dp(Tokens.SPACE_M), dp(Tokens.SPACE_M))
        val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(ImageView(context).apply {
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(c.primary)
        }, LayoutParams(dp(Tokens.ICON), dp(Tokens.ICON)).apply { marginEnd = dp(Tokens.SPACE_M) })
        val words = LinearLayout(context).apply { orientation = VERTICAL }
        if (title != null) words.addView(text(title, Tokens.TEXT_TITLE, c.onBackground))
        words.addView(text(description, Tokens.TEXT_CAPTION, c.muted))
        top.addView(words, LayoutParams(0, -2, 1f))
        top.addView(Ui.iconButton(context, R.drawable.ic_menu_dots_vertical, "Diagnostik mesin", onMenu),
            LayoutParams(dp(Tokens.TOUCH), dp(Tokens.TOUCH)))
        addView(top)
        status = text("", Tokens.TEXT_CAPTION, c.muted).apply { setPadding(0, dp(Tokens.SPACE_S), 0, 0) }
        addView(status)
        refreshEngine()
    }

    /** Baca ulang status mesin (membaca berkas; jangan dipanggil di setiap frame). */
    fun refreshEngine(testing: Boolean = false) {
        badge = EngineBadge.of(EngineAvailability.check(activity).status, testing)
        render()
    }

    /** Keterangan tambahan milik modul, mis. jumlah antrean. */
    fun setExtra(value: String?) {
        extra = value
        render()
    }

    private fun render() {
        val line = listOfNotNull(badge.label, storage(storageDir().usableSpace), extra).joinToString(" · ")
        status.text = SpannableString("● $line").apply {
            setSpan(ForegroundColorSpan(badge.state.tint(ThemeManager.current.colors)), 0, 1, 0)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        ModuleRouter.addEngineListener(engineChanged)
        refreshEngine()
    }

    override fun onDetachedFromWindow() {
        ModuleRouter.removeEngineListener(engineChanged)
        super.onDetachedFromWindow()
    }

    companion object {
        fun storage(bytes: Long) = String.format(Locale.US, "%.1f GB tersedia", bytes.coerceAtLeast(0) / 1e9)
    }
}
